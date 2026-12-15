package com.ebee.shop;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.ebee.shop.dto.ShopExtras;
import com.ebee.agent.entity.Agent;
import com.ebee.auth.service.JwtService;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.customer.entity.Customer;
import com.ebee.stock.dto.StockRequest;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.inventory.service.InventoryService;
import com.ebee.notification.model.NotificationResult;
import com.ebee.notification.model.SmsRequest;
import com.ebee.notification.sender.SmsSender;
import com.ebee.order.entity.Order;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Delivery fees, vouchers, timed deals, reviews, saved things and banners. */
@Transactional
@AutoConfigureMockMvc
class ShopFeaturesTest extends RealDatabaseTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper json;
    @Autowired private InventoryService inventory;
    @Autowired private CommissionRepository commissions;
    @Autowired private JwtService jwtService;
    @Autowired private com.ebee.shop.repository.CustomerSessionRepository customerSessions;
    @Autowired private com.ebee.checkout.service.DeliveryRateService rates;
    @Autowired private com.ebee.checkout.service.VoucherService vouchers;
    @Autowired private com.ebee.shop.service.BannerService banners;
    @Autowired private com.ebee.order.service.OrderService orderService;
    @MockBean private SmsSender sms;

    private final Map<String, String> redis = new HashMap<>();
    private final Map<String, String> codes = new HashMap<>();
    private Product product;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(stringRedisTemplate.opsForValue()).thenReturn(values);
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                .thenAnswer(call -> redis.putIfAbsent(call.getArgument(0), call.getArgument(1)) == null);
        when(values.increment(anyString())).thenAnswer(call -> Long.parseLong(
                redis.merge(call.getArgument(0), "1", (a, b) -> String.valueOf(Long.parseLong(a) + 1))));
        when(values.get(anyString())).thenAnswer(call -> redis.get(call.<String>getArgument(0)));
        org.mockito.Mockito.doAnswer(call -> redis.put(call.getArgument(0), call.getArgument(1)))
                .when(values).set(anyString(), anyString(), any(Duration.class));
        when(stringRedisTemplate.delete(anyString())).thenAnswer(call -> redis.remove(call.<String>getArgument(0)) != null);
        when(stringRedisTemplate.delete(anyCollection())).thenAnswer(call -> {
            call.<Collection<String>>getArgument(0).forEach(redis::remove);
            return 1L;
        });
        when(sms.send(any(SmsRequest.class))).thenAnswer(call -> {
            SmsRequest request = call.getArgument(0);
            var found = Pattern.compile("\\d{6}").matcher(request.getMessage());
            if (found.find()) {
                request.getPhoneNumbers().forEach(phone -> codes.put(phone, found.group()));
            }
            return NotificationResult.builder().success(true).build();
        });

        product = product("1000.00");
        StockRequest stock = new StockRequest();
        stock.setProductId(product.getId());
        stock.setQuantityChange(BigDecimal.valueOf(50));
        stock.setMovementType(StockMovementType.IN);
        stock.setUnitCost(new BigDecimal("600.00"));
        inventory.adjustStock(stock);
        // Everything below comes from a visitor, not from the admin who set the data up.
        TestSecurityContextHolder.clearContext();
    }

    private static String mobile() {
        return "07" + String.format("%08d", ThreadLocalRandom.current().nextInt(100_000_000));
    }

    private ResultActions send(String path, String body, Cookie... cookies) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(body);
        if (cookies.length > 0) {
            request.cookie(cookies);
        }
        return mockMvc.perform(request);
    }

    private static int statusOf(ResultActions result) {
        return result.andReturn().getResponse().getStatus();
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private Cookie signIn(String phone) throws Exception {
        redis.remove("shop:wait:" + phone);
        assertThat(statusOf(send("/api/shop/auth/code", "{\"phone\":\"" + phone + "\"}"))).isEqualTo(200);
        var response = send("/api/shop/auth/verify",
                "{\"phone\":\"" + phone + "\",\"code\":\"" + codes.get(phone) + "\"}").andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getHeader("Set-Cookie")).contains("HttpOnly").contains("SameSite=Strict")
                .contains("Path=/api/shop");
        return response.getCookie("shop_session");
    }

    private String order(int quantity) {
        return "{\"details\":{\"name\":\"Meena Kumar\",\"district\":\"Mannar\",\"address\":\"14 Temple Road\"},"
                + "\"items\":[{\"itemCode\":\"" + product.getItemCode() + "\",\"quantity\":" + quantity + "}]}";
    }

    private void fee(String amount) {
        rates.update(com.ebee.common.enums.District.MN,
                new com.ebee.checkout.dto.CheckoutDtos.RateUpdate(new BigDecimal(amount), 1, 3));
    }

    private String voucher(Integer maxUses) {
        String code = "SAVE" + suffix.toUpperCase();
        vouchers.create(new com.ebee.checkout.dto.CheckoutDtos.VoucherRequest(code,
                com.ebee.common.enums.DiscountType.PERCENTAGE, BigDecimal.TEN, null, maxUses, null, null, true));
        return code;
    }

    private String items(int quantity) {
        return "[{\"itemCode\":\"" + product.getItemCode() + "\",\"quantity\":" + quantity + "}]";
    }

    private String withCode(int quantity, String code) {
        return order(quantity).replace("}]}", "}],\"voucherCode\":\"" + code + "\"}");
    }

    private JsonNode quote(int quantity, String code) throws Exception {
        String voucher = code == null ? "" : ",\"voucherCode\":\"" + code + "\"";
        return data(send("/api/shop/quote", "{\"district\":\"Mannar\",\"items\":" + items(quantity) + voucher + "}"));
    }

    @Test
    void aVoucherAndADeliveryFeeReachTheOrderTheLedgerAndTheInvoice() throws Exception {
        fee("300.00");
        String code = voucher(null);

        JsonNode quoted = quote(2, code.toLowerCase());
        assertThat(quoted.get("itemsTotal").decimalValue()).isEqualByComparingTo("2000");
        assertThat(quoted.get("voucherDiscount").decimalValue()).isEqualByComparingTo("200");
        assertThat(quoted.get("deliveryFee").decimalValue()).isEqualByComparingTo("300");
        assertThat(quoted.get("total").decimalValue()).isEqualByComparingTo("2100");

        String phone = mobile();
        Cookie session = signIn(phone);
        ResultActions placed = send("/api/shop/orders", withCode(2, code), session);

        assertThat(statusOf(placed)).isEqualTo(201);
        java.util.UUID id = java.util.UUID.fromString(data(placed).get("id").asText());
        Order saved = orderRepository.findByIdWithDetails(id).orElseThrow();
        assertThat(saved.getTotalAmount()).isEqualByComparingTo("2100");
        assertThat(saved.getOutstandingBalance()).isEqualByComparingTo("2100");
        assertThat(saved.getDeliveryFee()).isEqualByComparingTo("300");
        assertThat(saved.getVoucherDiscount()).isEqualByComparingTo("200");
        assertThat(saved.getItems()).singleElement()
                .satisfies(item -> assertThat(item.getUnitPrice()).isEqualByComparingTo("900"));
        assertThat(customerRepository.findByPhoneNumber(phone).orElseThrow().getOutstandingBalance())
                .isEqualByComparingTo("2100");

        assertThat(statusOf(send("/api/shop/orders", withCode(1, code), session))).as("once a phone").isEqualTo(400);
        signInAsNewUser(com.ebee.user.enums.RoleType.ADMIN);
        assertThat(orderService.generateInvoicePdf(id)).isNotEmpty();
        assertThat(orderService.generateReceiptPdf(id)).isNotEmpty();
    }

    @Test
    void aVoucherStopsWhenItIsUsedUpOrUnknown() throws Exception {
        String code = voucher(1);
        assertThat(statusOf(send("/api/shop/orders", withCode(1, code), signIn(mobile())))).isEqualTo(201);

        assertThat(statusOf(send("/api/shop/orders", withCode(1, code), signIn(mobile())))).isEqualTo(400);
        assertThat(statusOf(send("/api/shop/orders", withCode(1, "NOPE"), signIn(mobile())))).isEqualTo(400);
    }

    @Test
    void aDealCountsOnlyWhileItRuns() throws Exception {
        product.setDiscountType("PERCENTAGE");
        product.setDiscountValue(BigDecimal.TEN);
        product.setDiscountEndsAt(java.time.LocalDateTime.now().minusMinutes(1));
        productRepository.saveAndFlush(product);
        assertThat(quote(1, null).get("total").decimalValue()).isEqualByComparingTo("1000");
        assertThat(search("&offers=true")).isEmpty();

        product.setDiscountEndsAt(java.time.LocalDateTime.now().plusDays(1));
        productRepository.saveAndFlush(product);
        assertThat(quote(1, null).get("total").decimalValue()).isEqualByComparingTo("900");
        assertThat(search("&offers=true")).hasSize(1);
        assertThat(search("&sort=price_asc&minPrice=850&maxPrice=950")).hasSize(1);
        assertThat(search("&sort=price_desc&minPrice=950")).isEmpty();
    }

    @Test
    void aBannerOpensTheProductsPickedForIt() throws Exception {
        ShopExtras.BannerResponse saved = banners.create(
                new ShopExtras.BannerRequest("Kitchen picks", null, 0, true, null, null, java.util.List.of(product.getId())));
        assertThat(saved.link()).isEqualTo("/?banner=" + saved.id());
        assertThat(saved.products()).extracting(ShopExtras.BannerProduct::id).containsExactly(product.getId());
        assertThat(search("&banner=" + saved.id())).hasSize(1);
        assertThat(search("&banner=" + java.util.UUID.randomUUID())).isEmpty();
        assertThat(banners.showing()).filteredOn(b -> b.id().equals(saved.id()))
                .allSatisfy(b -> assertThat(b.products()).isEmpty());

        // Turned off, its list goes with it; a different destination drops the picks.
        banners.update(saved.id(), new ShopExtras.BannerRequest("Kitchen picks", saved.link(), 0, false, null, null,
                java.util.List.of(product.getId())));
        assertThat(search("&banner=" + saved.id())).isEmpty();
        assertThat(banners.update(saved.id(), new ShopExtras.BannerRequest("Deals", "/?offers=true", 0, true,
                null, null, java.util.List.of())).products()).isEmpty();
        assertThatThrownBy(() -> banners.update(saved.id(), new ShopExtras.BannerRequest("Empty", saved.link(), 0,
                true, null, null, java.util.List.of()))).hasMessageContaining("at least one product");
        banners.delete(saved.id());
    }

    private JsonNode search(String filters) throws Exception {
        return data(mockMvc.perform(get("/api/products/shop?search=" + product.getItemCode() + filters))).get("products");
    }

    @Test
    void onlyAReceivedProductCanBeRated() throws Exception {
        String phone = mobile();
        Cookie session = signIn(phone);
        String id = data(send("/api/shop/orders", order(1), session)).get("id").asText();
        String path = "/api/shop/products/" + product.getId() + "/reviews";
        String body = "{\"rating\":4,\"comment\":\"Good cooker\"}";

        assertThat(statusOf(put(path, body, session))).isEqualTo(409);

        Order order = orderRepository.findById(java.util.UUID.fromString(id)).orElseThrow();
        order.setStatus(com.ebee.order.enums.OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(order);
        assertThat(statusOf(put(path, body, session))).isEqualTo(200);
        assertThat(statusOf(put(path, "{\"rating\":5}", session))).isEqualTo(200);

        String listed = mockMvc.perform(get(path)).andReturn().getResponse().getContentAsString();
        assertThat(listed).contains("Meena").doesNotContain("Kumar", phone);
        JsonNode reviews = json.readTree(listed).get("data");
        assertThat(reviews.get("count").asInt()).isEqualTo(1);
        assertThat(reviews.get("average").asDouble()).isEqualTo(5.0);
    }

    private ResultActions put(String path, String body, Cookie... cookies) throws Exception {
        var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (cookies.length > 0) {
            request.cookie(cookies);
        }
        return mockMvc.perform(request);
    }

    @Test
    void savedProductsAndAddressesBelongToTheirPhone() throws Exception {
        Cookie mine = signIn(mobile());
        Cookie other = signIn(mobile());

        assertThat(statusOf(put("/api/shop/saved/" + product.getId(), "", mine))).isEqualTo(200);
        assertThat(statusOf(put("/api/shop/saved/" + product.getId(), "", mine))).isEqualTo(200);
        String address = data(send("/api/shop/addresses",
                "{\"label\":\"Home\",\"district\":\"Mannar\",\"address\":\"14 Temple Road\"}", mine)).get("id").asText();
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/shop/addresses/" + address).cookie(other));

        assertThat(data(mockMvc.perform(get("/api/shop/saved").cookie(mine)))).hasSize(1);
        assertThat(data(mockMvc.perform(get("/api/shop/saved").cookie(other)))).isEmpty();
        assertThat(data(mockMvc.perform(get("/api/shop/addresses").cookie(mine)))).hasSize(1);
        assertThat(statusOf(put("/api/shop/saved/" + product.getId(), ""))).isEqualTo(401);
    }

    @Test
    void visitorsSeeRunningBannersAndOnlyTheOfficeChangesSettings() throws Exception {
        signInAsNewUser(com.ebee.user.enums.RoleType.ADMIN);
        String title = "Running " + suffix;
        banners.create(new com.ebee.shop.dto.ShopExtras.BannerRequest(title, "/?category=Furniture", 0, true, null, null, null));
        banners.create(new com.ebee.shop.dto.ShopExtras.BannerRequest("Over " + suffix, null, 0, true, null,
                java.time.LocalDateTime.now().minusDays(1), null));
        TestSecurityContextHolder.clearContext();
        SecurityContextHolder.clearContext();

        String shown = mockMvc.perform(get("/api/shop/banners")).andReturn().getResponse().getContentAsString();
        assertThat(shown).contains(title).doesNotContain("Over " + suffix);
        for (String path : List.of("/api/shop/brands", "/api/shop/delivery-rates")) {
            assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getStatus()).as(path).isEqualTo(200);
        }

        String agent = "Bearer " + jwtService.generateToken(new UsernamePasswordAuthenticationToken(
                agent().getUser().getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        TestSecurityContextHolder.clearContext();
        SecurityContextHolder.clearContext();
        for (String path : List.of("/api/checkout/vouchers", "/api/checkout/delivery-rates",
                "/api/shop-admin/banners", "/api/shop-admin/reviews")) {
            assertThat(mockMvc.perform(get(path)).andReturn().getResponse().getStatus()).as(path).isEqualTo(401);
            assertThat(mockMvc.perform(get(path).header("Authorization", agent)).andReturn().getResponse().getStatus())
                    .as(path).isEqualTo(403);
        }
    }
}
