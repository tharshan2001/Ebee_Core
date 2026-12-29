package com.ebee.smallchecks;

import com.ebee.agent.entity.Agent;
import com.ebee.agent.service.AgentService;
import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.service.CategoryService;
import com.ebee.commission.entity.Commission;
import com.ebee.commission.enums.CommissionStatus;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.commission.service.CommissionPaymentService;
import com.ebee.commission.service.CommissionQueryService;
import com.ebee.common.enums.DiscountType;
import com.ebee.location.dto.LocationRequest;
import com.ebee.location.entity.Location;
import com.ebee.location.service.LocationService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.service.ProductService;
import com.ebee.report.service.FinancialReportService;
import com.ebee.support.RealDatabaseTest;
import com.ebee.trip.entity.Trip;
import com.ebee.trip.service.TripMeters;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Small rules and messages found in the three-year test. */
@Transactional
@AutoConfigureMockMvc
class SmallChecksTest extends RealDatabaseTest {

    @Autowired private MockMvc mvc;
    @Autowired private CategoryService categories;
    @Autowired private ProductService products;
    @Autowired private LocationService locations;
    @Autowired private CommissionRepository commissions;
    @Autowired private CommissionPaymentService payments;
    @Autowired private CommissionQueryService commissionList;
    @Autowired private AgentService agents;
    @Autowired private FinancialReportService reports;
    @Autowired private EntityManager em;

    private ProductRequest honey(String price) {
        CategoryRequest category = new CategoryRequest();
        category.setName("Cat " + java.util.UUID.randomUUID());
        categories.createCategory(category);
        ProductRequest request = new ProductRequest();
        request.setName("Honey " + suffix);
        request.setCategory(category.getName());
        request.setPrice(new BigDecimal(price));
        return request;
    }

    private Commission commission(Agent agent, String amount, CommissionStatus status, int daysAgo) {
        return commissions.save(Commission.builder().agent(agent).order(order(agent, customer(), "1000.00"))
                .orderAmount(new BigDecimal("1000.00")).commissionRate(new BigDecimal("7.5"))
                .commissionAmount(new BigDecimal(amount)).status(status)
                .calculatedAt(LocalDateTime.now().minusDays(daysAgo)).approvedAt(LocalDateTime.now().minusDays(daysAgo)).build());
    }

    @Test
    void aProductNeedsANameAndADiscountNotAboveItsPrice() {
        ProductRequest blank = honey("500");
        blank.setName("  ");
        assertThatThrownBy(() -> products.createProduct(blank)).hasMessage("Name is required");

        ProductRequest tooMuch = honey("500");
        tooMuch.setDiscountType(DiscountType.FIXED);
        tooMuch.setDiscountValue(new BigDecimal("900"));
        assertThatThrownBy(() -> products.createProduct(tooMuch)).hasMessage("The discount is more than the price");

        tooMuch.setDiscountValue(new BigDecimal("500"));
        ProductResponse saved = products.createProduct(tooMuch);
        ProductRequest cheaper = new ProductRequest();
        cheaper.setPrice(new BigDecimal("400"));
        assertThatThrownBy(() -> products.updateProduct(saved.getId(), cheaper)).hasMessage("The discount is more than the price");
        ProductRequest unnamed = new ProductRequest();
        unnamed.setName(" ");
        assertThatThrownBy(() -> products.updateProduct(saved.getId(), unnamed)).hasMessage("Name is required");
    }

    @Test
    void aLocationWithStockCannotBeSwitchedOff() {
        Location store = locations.create(new LocationRequest("V-" + suffix, "Vavuniya store", Location.Type.values()[0], null, null, true, false));
        LocationRequest off = new LocationRequest(store.getCode(), "Vavuniya store", store.getType(), null, null, false, false);
        ProductResponse product = products.createProduct(honey("500"));
        em.flush();
        em.createNativeQuery("INSERT INTO inventory (id, product_id, location_id, quantity, reserved_quantity, created_at, updated_at) "
                        + "VALUES (gen_random_uuid(), ?1, ?2, 3, 0, now(), now())")
                .setParameter(1, product.getId()).setParameter(2, store.getId()).executeUpdate();
        assertThatThrownBy(() -> locations.update(store.getId(), off)).hasMessageContaining("still holds stock");

        em.createNativeQuery("UPDATE inventory SET quantity = 0 WHERE location_id = ?1").setParameter(1, store.getId()).executeUpdate();
        assertThat(locations.update(store.getId(), off).isActive()).isFalse();
    }

    @Test
    void whatAgentsGetIsAfterWhatTheyOwe() {
        BigDecimal before = reports.getCommissionLiability().getReadyToPay();
        Agent owes = agent();
        owes.setClawbackBalance(new BigDecimal("135.00"));
        agentRepository.save(owes);
        Commission paid = commission(owes, "200.00", CommissionStatus.PROCESSING, 3);
        commission(owes, "50.00", CommissionStatus.PROCESSING, 2);
        commission(agent(), "75.00", CommissionStatus.PROCESSING, 1);
        em.flush();
        assertThat(reports.getCommissionLiability().getReadyToPay().subtract(before)).isEqualByComparingTo("190.00");

        // 200 less the 135 owed; only this agent's own 50 is left
        var result = payments.payBatch(List.of(paid.getId()));
        assertThat(result.getTotalPaid()).isEqualByComparingTo("65.00");
        assertThat(result.getRemainingAvailable()).isEqualByComparingTo("50.00");
    }

    @Test
    void anAgentsHistoryIsNewestFirstAndTheirSalesAgreeWithIt() {
        Agent agent = agent();
        for (int days : new int[]{5, 1, 9}) commission(agent, "75.00", CommissionStatus.APPROVED, days);
        em.flush();
        em.clear();
        var history = commissionList.getCommissionsByAgent(agent.getId());
        assertThat(history).extracting(c -> c.getCalculatedAt()).isSortedAccordingTo(java.util.Comparator.reverseOrder());
        assertThat(agents.getAgentById(agent.getId()).getTotalSales()).isEqualByComparingTo("3000.00")
                .isEqualByComparingTo(history.get(0).getAgentTotalSales());
    }

    @Test
    void meterReadingsAndMileageAddUp() {
        Trip trip = new Trip();
        trip.setStartMeterKm(TripMeters.reading(new BigDecimal("16714.0"), "Start meter"));
        TripMeters.close(trip, new BigDecimal("16764.55"));
        assertThat(trip.getEndMeterKm()).isEqualByComparingTo("16764.6");
        assertThat(trip.getMileageKm()).isEqualByComparingTo("50.6");
    }

    @Test
    void refusalsSayWhatIsWrong() throws Exception {
        var office = user(admin.getEmail()).roles("ADMIN");
        mvc.perform(get("/api/shop/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Sign in to continue"));
        mvc.perform(multipart("/api/driver/profile/photo").with(user("d@ebee.test").roles("DRIVER")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Choose a file first"));
        mvc.perform(post("/api/customers").with(office).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"" + "a".repeat(300) + "\",\"lastName\":\"B\",\"phoneNumber\":\"" + nextPhone() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("First name can have at most 100 characters")));
        mvc.perform(post("/api/orders/" + java.util.UUID.randomUUID() + "/payment").with(office).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":0.001,\"paymentMethod\":\"CASH\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("The smallest payment is 0.01")));
        mvc.perform(post("/api/suppliers").with(office).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Wax\",\"addressLine1\":\"1 Main St\",\"city\":\"Mannar\",\"email\":\"nope\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("This is not an email address")));
    }
}
