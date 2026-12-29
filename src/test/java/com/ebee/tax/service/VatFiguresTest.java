package com.ebee.tax.service;

import com.ebee.finance.dto.VatPaymentRequest;
import com.ebee.finance.service.VatPaymentService;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import com.ebee.tax.dto.BusinessSettingsRequest;
import com.ebee.tax.dto.TaxRateRequest;
import com.ebee.tax.dto.VatReport;
import com.ebee.tax.entity.TaxRate;
import com.ebee.tax.entity.VatEntry;
import com.ebee.tax.repository.VatEntryRepository;
import com.ebee.shop.entity.SavedProduct;
import com.ebee.shop.repository.SavedProductRepository;
import com.ebee.shop.service.SavedService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/** What the VAT page says is due, VAT rates in use, and the prices a shopper sees. */
@Transactional
@AutoConfigureMockMvc
class VatFiguresTest extends RealDatabaseTest {

    @Autowired private VatService vat;
    @Autowired private VatPaymentService payments;
    @Autowired private com.ebee.finance.service.MoneyAccountService money;
    @Autowired private VatEntryRepository entries;
    @Autowired private TaxService taxes;
    @Autowired private SavedService savedProducts;
    @Autowired private SavedProductRepository saved;
    @Autowired private MockMvc mockMvc;

    private final LocalDate today = LocalDate.now();
    private final LocalDate lastMonth = today.withDayOfMonth(1).minusMonths(1);
    private final LocalDate monthBefore = lastMonth.minusMonths(1);

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @BeforeEach
    void noVatYet() {
        entries.deleteAll();
        entries.flush();
    }

    private void sold(LocalDate on, String tax) {
        entries.saveAndFlush(new VatEntry(on, VatEntry.Direction.OUTPUT, VatEntry.SourceType.ORDER, UUID.randomUUID(), "S",
                bd("1000"), bd(tax)));
    }

    private void bought(LocalDate on, String tax) {
        entries.saveAndFlush(new VatEntry(on, VatEntry.Direction.INPUT, VatEntry.SourceType.PURCHASE_RECEIPT, UUID.randomUUID(), "P",
                bd("1000"), bd(tax)));
    }

    private void paid(LocalDate on, String amount) {
        entries.saveAndFlush(new VatEntry(on, VatEntry.Direction.OUTPUT, VatEntry.SourceType.REMITTANCE, UUID.randomUUID(), null,
                BigDecimal.ZERO, bd(amount).negate()));
    }

    private void assertMonth(LocalDate first, String broughtForward, String payable, String paid, String due) {
        VatReport r = vat.report(first, first.plusMonths(1).minusDays(1));
        assertThat(r.broughtForward()).as("from before").isEqualByComparingTo(broughtForward);
        assertThat(r.vatPayable()).as("payable").isEqualByComparingTo(payable);
        assertThat(r.vatPaid()).as("paid").isEqualByComparingTo(paid);
        assertThat(r.balanceDue()).as("due").isEqualByComparingTo(due);
    }

    @Test
    void aPaymentSettlesTheOldestVatFirstWhateverMonthItIsPaidIn() {
        sold(monthBefore.plusDays(3), "8421.86");
        paid(lastMonth, "8421.86");                 // the month before, paid on the 1st
        sold(lastMonth.plusDays(4), "20593.62");

        assertMonth(monthBefore, "0", "8421.86", "8421.86", "0");
        assertMonth(lastMonth, "0", "20593.62", "0", "20593.62");

        payments.pay(new VatPaymentRequest(bd("20593.62"), money.getDefaults().get("CASH"), null));
        assertMonth(lastMonth, "0", "20593.62", "20593.62", "0");
        assertMonth(monthBefore, "0", "8421.86", "8421.86", "0");
    }

    @Test
    void whatWasLeftUnpaidIsBroughtForward() {
        sold(monthBefore, "1000");
        paid(lastMonth, "400");
        sold(lastMonth, "500");

        assertMonth(monthBefore, "0", "1000", "400", "600");
        assertMonth(lastMonth, "600", "500", "0", "1100");
    }

    @Test
    void aMonthInCreditLowersTheNextOne() {
        bought(monthBefore, "300");
        sold(lastMonth, "1000");
        assertMonth(monthBefore, "0", "-300", "0", "-300");
        assertMonth(lastMonth, "-300", "1000", "0", "700");

        paid(today, "700");
        assertMonth(monthBefore, "0", "-300", "0", "-300");
        assertMonth(lastMonth, "-300", "1000", "700", "0");
    }

    private TaxRate vatOn(boolean pricesIncludeTax) {
        taxes.updateSettings(new BusinessSettingsRequest(true, "123456789-7000", pricesIncludeTax));
        return taxes.createRate(new TaxRateRequest("VAT " + suffix, bd("18"), true));
    }

    @Test
    void aRateProductsUseCannotBeSwitchedOff() {
        TaxRate rate = vatOn(false);
        Product honey = product("1450.00");
        honey.setTaxRateId(rate.getId());
        productRepository.saveAndFlush(honey);

        TaxRateRequest off = new TaxRateRequest(rate.getName(), bd("18"), false);
        assertThatThrownBy(() -> taxes.updateRate(rate.getId(), off)).hasMessageContaining("1 product uses this rate");

        honey.setTaxRateId(null);
        productRepository.saveAndFlush(honey);
        assertThat(taxes.updateRate(rate.getId(), off).isActive()).isFalse();
    }

    @Test
    void shoppersSeeTheVatInThePriceAndAdminsThePriceTheySet() throws Exception {
        Product honey = product("1450.00");
        honey.setTaxRateId(vatOn(false).getId());
        productRepository.saveAndFlush(honey);
        String phone = "07" + suffix.replaceAll("\\D", "1").substring(0, 8);
        saved.saveAndFlush(new SavedProduct(phone, honey));

        mockMvc.perform(get("/api/products/" + honey.getId())).andExpect(jsonPath("$.data.price").value(1450.00));
        TestSecurityContextHolder.clearContext();

        mockMvc.perform(get("/api/products/" + honey.getId()))
                .andExpect(jsonPath("$.data.price").value(1711.00)).andExpect(jsonPath("$.data.effectivePrice").value(1711.00));
        assertThat(savedProducts.products(phone)).singleElement()
                .satisfies(p -> assertThat(p.price()).isEqualByComparingTo("1711.00"));
    }

    @Test
    void pricesThatAlreadyIncludeVatStayAsTheyAre() throws Exception {
        Product honey = product("1450.00");
        honey.setTaxRateId(vatOn(true).getId());
        productRepository.saveAndFlush(honey);
        TestSecurityContextHolder.clearContext();

        mockMvc.perform(get("/api/products/" + honey.getId())).andExpect(jsonPath("$.data.price").value(1450.00));
    }
}
