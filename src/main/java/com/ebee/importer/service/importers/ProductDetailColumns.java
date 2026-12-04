package com.ebee.importer.service.importers;

import com.ebee.category.entity.Category;
import com.ebee.category.repository.CategoryRepository;
import com.ebee.category.service.SubCategoryService;
import com.ebee.common.enums.DiscountType;
import com.ebee.importer.service.ImportRow;
import com.ebee.importer.service.RowError;
import com.ebee.pricing.entity.Unit;
import com.ebee.pricing.service.PricingService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.entity.Product;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The rest of the product form, as optional columns of the product import: sub-category, stock unit, discounts,
 * stock alert, shelf life, weight, tags and "not for selling". A blank cell leaves what is stored.
 */
@Component
public class ProductDetailColumns {

    private static final BigDecimal MAX_NUMBER = new BigDecimal("9999999");
    private static final BigDecimal MAX_DAYS = new BigDecimal("36500");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final CategoryRepository categoryRepository;
    private final SubCategoryService subCategoryService;
    private final PricingService pricingService;

    public ProductDetailColumns(CategoryRepository categoryRepository, SubCategoryService subCategoryService,
                         PricingService pricingService) {
        this.categoryRepository = categoryRepository;
        this.subCategoryService = subCategoryService;
        this.pricingService = pricingService;
    }

    private record Discount(DiscountType type, BigDecimal value) {
    }

    /** Units stock can be counted in, by lower-case name and short name. */
    Map<String, UUID> units() {
        Map<String, UUID> units = new HashMap<>();
        List<Unit> counted = pricingService.listUnits().stream().filter(unit -> !unit.isPack()).toList();
        counted.forEach(unit -> units.put(unit.getShortName().toLowerCase(Locale.ROOT), unit.getId()));
        // A full name wins over another unit's short name.
        counted.forEach(unit -> units.put(unit.getName().toLowerCase(Locale.ROOT), unit.getId()));
        return units;
    }

    void validate(ImportRow row, Product existing, Map<String, UUID> units, List<RowError> errors,
                  List<RowError> notices) {
        row.maxLength("sub_category", 100, errors);
        row.maxLength("tags", 1000, errors);
        String unit = row.text("unit");
        if (unit != null && !units.containsKey(unit.toLowerCase(Locale.ROOT))) {
            errors.add(new RowError(row.rowNumber(), "unit", "there is no unit '" + unit + "' (add it on the Units page)"));
        }
        number(row, "alert_quantity", MAX_NUMBER, errors);
        number(row, "weight", MAX_NUMBER, errors);
        BigDecimal days = number(row, "shelf_life_days", MAX_DAYS, errors);
        if (days != null && days.stripTrailingZeros().scale() > 0) {
            errors.add(new RowError(row.rowNumber(), "shelf_life_days", "must be a whole number of days"));
        }
        row.bool("not_for_selling", errors);
        discount(row, "discount_type", "discount_value", errors);
        discount(row, "max_discount_type", "max_discount_value", errors).ifPresent(max -> {
            BigDecimal price = row.decimal("price", false, true, new ArrayList<>());
            if (price == null) {
                price = existing == null || existing.getPrice() == null ? BigDecimal.ZERO : existing.getPrice();
            }
            if (max.type() == DiscountType.FIXED && max.value().compareTo(price) > 0) {
                errors.add(new RowError(row.rowNumber(), "max_discount_value", "is more than the price"));
            }
        });
        String sub = row.text("sub_category");
        String category = row.text("category");
        if (sub != null && category != null && !subCategoryService.belongsTo(category, sub)) {
            notices.add(new RowError(row.rowNumber(), "sub_category", "'" + sub + "' will be added to " + category));
        }
    }

    /** Puts the row's cells on the request, creating the sub-category if its category lacks it. */
    void fill(ProductRequest request, ImportRow row) {
        List<RowError> ignored = new ArrayList<>();
        String sub = row.text("sub_category");
        if (sub != null) {
            addSubCategory(request.getCategory(), sub);
            request.setSubCategory(sub);
        }
        request.setTags(row.text("tags"));
        request.setAlertQuantity(row.decimal("alert_quantity", false, false, ignored));
        request.setWeight(row.decimal("weight", false, false, ignored));
        BigDecimal days = row.decimal("shelf_life_days", false, false, ignored);
        request.setShelfLifeDays(days == null ? null : days.intValue());
        request.setNotForSelling(row.bool("not_for_selling", ignored));
        discount(row, "discount_type", "discount_value", ignored).ifPresent(d -> {
            request.setDiscountType(d.type());
            request.setDiscountValue(d.value());
            request.setDiscountFieldsSet(true);
        });
        discount(row, "max_discount_type", "max_discount_value", ignored).ifPresent(d -> {
            request.setMaxDiscountType(d.type());
            request.setMaxDiscountValue(d.value());
            request.setMaxDiscountFieldsSet(true);
        });
    }

    /** The stock unit is set once the product exists. */
    void setUnit(UUID productId, ImportRow row, Map<String, UUID> units) {
        String unit = row.text("unit");
        if (unit != null) {
            pricingService.setProductBaseUnit(productId, units.get(unit.toLowerCase(Locale.ROOT)));
        }
    }

    private void addSubCategory(String categoryName, String sub) {
        if (subCategoryService.belongsTo(categoryName, sub)) {
            return;
        }
        Category category = categoryRepository.findByNameIgnoreCaseAndIsActiveTrue(categoryName).orElseThrow();
        List<String> names = new ArrayList<>(subCategoryService.namesOf(category.getId()));
        names.add(sub);
        subCategoryService.replace(category.getId(), category.getName(), names);
    }

    private static BigDecimal number(ImportRow row, String column, BigDecimal max, List<RowError> errors) {
        BigDecimal value = row.decimal(column, false, false, errors);
        row.maxValue(column, value, max, errors);
        return value;
    }

    private static Optional<Discount> discount(ImportRow row, String typeColumn, String valueColumn,
                                               List<RowError> errors) {
        String typed = row.text(typeColumn);
        BigDecimal value = number(row, valueColumn, MAX_NUMBER, errors);
        if (typed == null && row.text(valueColumn) == null) {
            return Optional.empty();
        }
        if (typed == null) {
            errors.add(new RowError(row.rowNumber(), typeColumn, "say percentage or fixed"));
            return Optional.empty();
        }
        DiscountType type = switch (typed.toLowerCase(Locale.ROOT)) {
            case "percentage", "percent", "%" -> DiscountType.PERCENTAGE;
            case "fixed", "amount" -> DiscountType.FIXED;
            default -> null;
        };
        if (type == null) {
            errors.add(new RowError(row.rowNumber(), typeColumn, "'" + typed + "' must be percentage or fixed"));
            return Optional.empty();
        }
        if (value == null) {
            if (row.text(valueColumn) == null) {
                errors.add(new RowError(row.rowNumber(), valueColumn, "is required with " + typeColumn));
            }
            return Optional.empty();
        }
        if (type == DiscountType.PERCENTAGE && value.compareTo(HUNDRED) > 0) {
            errors.add(new RowError(row.rowNumber(), valueColumn, "a percentage can't be above 100"));
            return Optional.empty();
        }
        return Optional.of(new Discount(type, value));
    }
}
