package com.ebee.product;

import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.dto.CategoryResponse;
import com.ebee.category.service.CategoryService;
import com.ebee.combo.controller.ComboController;
import com.ebee.combo.dto.ComboItemRequest;
import com.ebee.combo.dto.ComboRequest;
import com.ebee.combo.dto.ComboRuleRequest;
import com.ebee.combo.enums.ComboRuleType;
import com.ebee.combo.service.ComboService;
import com.ebee.common.enums.DiscountType;
import com.ebee.importer.entity.ImportJob;
import com.ebee.importer.service.ImportService;
import com.ebee.importer.service.ImportType;
import com.ebee.inventory.service.InventoryService;
import com.ebee.pricing.service.PricingService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.entity.Product;
import com.ebee.product.service.ProductService;
import com.ebee.support.RealDatabaseTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Transactional
class ProductsAndPricingFixesTest extends RealDatabaseTest {

    @Autowired private CategoryService categoryService;
    @Autowired private ProductService productService;
    @Autowired private PricingService pricingService;
    @Autowired private ComboService comboService;
    @Autowired private ComboController comboController;
    @Autowired private InventoryService inventoryService;
    @Autowired private ImportService importService;
    @Autowired private EntityManager entityManager;

    @Autowired private org.springframework.web.context.WebApplicationContext context;
    @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private CategoryResponse category(String name) {
        CategoryRequest request = new CategoryRequest();
        request.setName(name);
        return categoryService.createCategory(request);
    }

    @Test
    void renamingACategoryTakesItsProductsAlong() {
        CategoryResponse drinks = category("Drinks " + suffix);
        Product product = product("100.00");
        product.setCategory(drinks.getName());
        productRepository.saveAndFlush(product);

        CategoryRequest rename = new CategoryRequest();
        rename.setName("Beverages " + suffix);
        categoryService.updateCategory(drinks.getId(), rename);
        entityManager.flush();
        entityManager.clear();

        assertThat(productRepository.findById(product.getId()).orElseThrow().getCategory())
                .isEqualTo("Beverages " + suffix);
    }

    @Test
    void aProductTakesTheCategorysOwnSpelling() {
        category("Snacks " + suffix);
        ProductRequest request = new ProductRequest();
        request.setName("Crisps " + suffix);
        request.setCategory("snacks " + suffix);
        request.setPrice(BigDecimal.TEN);

        assertThat(productService.createProduct(request).getCategory()).isEqualTo("Snacks " + suffix);
    }

    @Test
    void aMaximumDiscountAboveThePriceIsRefusedWithoutSendingThePrice() {
        Product product = product("100.00");
        ProductRequest request = new ProductRequest();
        request.setMaxDiscountType(DiscountType.FIXED);
        request.setMaxDiscountValue(new BigDecimal("150"));
        request.setMaxDiscountFieldsSet(true);

        assertThatThrownBy(() -> productService.updateProduct(product.getId(), request))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPriceGroupCannotTakeAnothersName() {
        pricingService.createGroup("Retail " + suffix, null);
        var wholesale = pricingService.createGroup("Wholesale " + suffix, null);

        assertThatThrownBy(() -> pricingService.updateGroup(wholesale.getId(), "retail " + suffix, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anUnknownSortFieldInProductSearchIsRefused() {
        assertThatThrownBy(() -> productService.searchProductsAdvanced(null, null, null, null, "nope", "desc", 0, 12))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anEmptyProductSearchHasNoPages() {
        var none = productService.searchProductsAdvanced("zzz-" + suffix, null, null, null, "createdAt", "desc", 0, 12);

        assertThat(none.getTotalPages()).isZero();
    }

    @Test
    void anUnknownSortFieldInTheComboListIsRefused() {
        assertThatThrownBy(() -> comboController.listActiveCombos(null, 0, 20, "nope", "desc"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static ComboItemRequest item(Product product, String quantity) {
        ComboItemRequest item = new ComboItemRequest();
        item.setProductId(product.getId());
        item.setQuantity(new BigDecimal(quantity));
        return item;
    }

    private ComboRequest combo(List<ComboItemRequest> items, Product free) {
        ComboRequest request = new ComboRequest();
        request.setName("Combo " + suffix);
        request.setItems(items);
        if (free != null) {
            ComboRuleRequest rule = new ComboRuleRequest();
            rule.setRuleType(ComboRuleType.FREE_PRODUCT);
            rule.setFreeProductId(free.getId());
            request.setRule(rule);
        }
        return request;
    }

    @Test
    void theSameProductTwiceInAComboIsRefused() {
        Product product = product("100.00");

        assertThatThrownBy(() -> comboService.createCombo(combo(List.of(item(product, "1"), item(product, "2")), null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aProductWithVariationsCannotBeGivenFree() {
        Product header = product("100.00");
        header.setProductType("VARIABLE");
        productRepository.saveAndFlush(header);

        assertThatThrownBy(() -> comboService.createCombo(combo(List.of(item(product("50.00"), "1")), header)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aFreeProductThatIsAlsoAnItemCountsItsStockOnce() {
        Product product = product("100.00");
        inventoryService.createInventory(product.getId(), BigDecimal.ZERO, BigDecimal.ZERO);
        inventoryService.addOpeningStock(null, List.of(product.getId()), List.of(BigDecimal.TEN),
                List.of(BigDecimal.ONE), null, List.of("test"));

        // Each set takes 2 and gives 1 more free: 10 in stock makes 3 sets, not 5.
        var response = comboService.createCombo(combo(List.of(item(product, "2")), product));

        assertThat(response.getAvailableQuantity()).isEqualByComparingTo("3");
    }

    @Test
    void openingStockCannotBeImportedForAProductWithVariations() throws Exception {
        Product header = product("100.00");
        header.setProductType("VARIABLE");
        productRepository.saveAndFlush(header);
        String csv = "item_code,quantity,unit_cost\n" + header.getItemCode() + ",5,10\n";

        var result = importService.run(ImportType.OPENING_STOCK,
                new MockMultipartFile("file", "stock.csv", "text/csv", csv.getBytes()), true);

        assertThat(result.status()).isEqualTo(ImportJob.Status.INVALID);
    }

    @Test
    void searchResultsFollowTheChosenSort() {
        Product cheap = product("10.00");
        productRepository.saveAndFlush(cheap);
        Product dear = productRepository.saveAndFlush(product("90.00"));

        var found = productService.searchProductsAdvanced(suffix, null, null, null, "price", "asc", 0, 12);

        assertThat(found.getProducts()).extracting(p -> p.getId()).containsExactly(cheap.getId(), dear.getId());
    }

    @Test
    void stockNeededByTwoLinesOfOneProductIsAddedUp() {
        Product product = product("100.00");
        inventoryService.createInventory(product.getId(), BigDecimal.ZERO, BigDecimal.ZERO);
        inventoryService.addOpeningStock(null, List.of(product.getId()), List.of(BigDecimal.TEN),
                List.of(BigDecimal.ONE), null, List.of("test"));

        assertThatThrownBy(() -> inventoryService.checkStockAvailability(
                List.of(product.getId(), product.getId()), List.of(new BigDecimal("6"), new BigDecimal("6"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anEmptyTaxRateRemovesItAndLeavingItOutKeepsIt() throws Exception {
        java.util.UUID rate = java.util.UUID.randomUUID();
        jdbc.update("INSERT INTO tax_rates (id, name, rate, is_active) VALUES (?, ?, 18, true)", rate, "VAT " + suffix);
        Product product = product("100.00");
        product.setTaxRateId(rate);
        productRepository.saveAndFlush(product);
        var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup(context).build();
        var url = "/api/products/" + product.getId();
        var patch = org.springframework.http.HttpMethod.PATCH;

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(patch, url)
                        .param("name", "Renamed " + suffix))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        assertThat(productRepository.findById(product.getId()).orElseThrow().getTaxRateId()).isEqualTo(rate);

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart(patch, url)
                        .param("taxRateId", ""))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        assertThat(productRepository.findById(product.getId()).orElseThrow().getTaxRateId()).isNull();
    }
}
