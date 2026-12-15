package com.ebee.assistant.service.task;

import com.ebee.assistant.dto.ActionPreview;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.purchase.dto.PurchaseOrderItemRequest;
import com.ebee.purchase.dto.PurchaseOrderRequest;
import com.ebee.purchase.dto.PurchaseOrderResponse;
import com.ebee.purchase.service.PurchaseOrderService;
import com.ebee.supplier.dto.SupplierResponse;
import com.ebee.supplier.service.SupplierService;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Orders one product from a supplier. Order only: nothing is received into stock and nothing is paid. */
@Service
public class PurchaseOrderTask implements ChatTask {

    private final SupplierService supplierService;
    private final ProductRepository productRepository;
    private final PurchaseTerms purchaseTerms;
    private final PurchaseOrderService purchaseOrderService;

    public PurchaseOrderTask(SupplierService supplierService, ProductRepository productRepository,
                             PurchaseTerms purchaseTerms, PurchaseOrderService purchaseOrderService) {
        this.supplierService = supplierService;
        this.productRepository = productRepository;
        this.purchaseTerms = purchaseTerms;
        this.purchaseOrderService = purchaseOrderService;
    }

    @Override
    public String type() {
        return "action-purchase";
    }

    @Override
    public List<Slot> slots() {
        return List.of(
                new Slot("supplier", "supplier", "Which supplier is it from?", List.of("supplier", "vendor"), false, false),
                new Slot("product", "product", "Which product?", List.of("product", "item"), false, false),
                new Slot("quantity", "quantity", "How many, or how much?", List.of("quantity", "qty", "amount"), true, false),
                new Slot("price", "unit price", "What is the price for one unit?", List.of("price", "unit price", "rate"), true, false));
    }

    @Override
    public Map<String, String> read(String key, String answer, Map<String, String> values) {
        return switch (key) {
            case "supplier" -> {
                SupplierResponse supplier = Answers.pick(answer,
                        supplierService.searchSuppliers(answer.strip()).stream().filter(SupplierResponse::isActive).toList(),
                        SupplierResponse::name, "supplier");
                yield Map.of(key, supplier.name(), "supplierId", supplier.id().toString());
            }
            case "product" -> {
                List<Product> found = products(answer.strip());
                // Two products can share a name; the item code then tells them apart (and can be typed).
                Product product = Answers.pick(answer, found, p -> found.stream()
                        .filter(other -> other.getName().equalsIgnoreCase(p.getName())).count() > 1
                        ? p.getName() + " (" + p.getItemCode() + ")" : p.getName(), "product");
                yield Map.of(key, product.getName(), "productId", product.getId().toString());
            }
            case "quantity" -> Map.of(key, Answers.positive(answer, "quantity").toPlainString());
            default -> {
                BigDecimal price = Answers.positive(answer, "unit price");
                if (price.scale() > 2) {
                    throw new IllegalArgumentException("A price can have at most 2 decimals.");
                }
                yield Map.of(key, price.toPlainString());
            }
        };
    }

    /** Active products whose name or code contains the words typed, whatever their case. */
    private List<Product> products(String term) {
        return productRepository.findAllById(
                productRepository.findProductIdsBySearchTerm(term, PageRequest.of(0, 20,
                        org.springframework.data.domain.Sort.by("createdAt").descending())).getContent());
    }

    @Override
    public Summary check(Map<String, String> values) {
        BigDecimal quantity = Answers.positive(values.getOrDefault("quantity", ""), "quantity");
        BigDecimal price = Answers.positive(values.getOrDefault("price", ""), "unit price");
        PurchaseTerms.Terms terms = purchaseTerms.check(id(values, "supplierId"), id(values, "productId"), quantity, price);
        List<ActionPreview.Line> lines = new ArrayList<>();
        lines.add(new ActionPreview.Line("Supplier", terms.supplierName()));
        lines.add(new ActionPreview.Line("Product", terms.productName()));
        lines.add(new ActionPreview.Line("Quantity", quantity.toPlainString()));
        lines.add(new ActionPreview.Line("Unit price", Answers.money(price)));
        if (terms.tax().signum() > 0) {
            lines.add(new ActionPreview.Line("VAT", Answers.money(terms.tax())));
        }
        lines.add(new ActionPreview.Line("Total", Answers.money(terms.total())));
        return new Summary("Purchase order", lines, "Order only: nothing is received into stock or paid.",
                "Create order");
    }

    private static UUID id(Map<String, String> values, String key) {
        try {
            return UUID.fromString(values.getOrDefault(key, ""));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Choose the supplier and product again.");
        }
    }

    @Override
    public AssistantReply.Link execute(Map<String, String> values, UUID userId) {
        PurchaseOrderResponse order = purchaseOrderService.createOrder(new PurchaseOrderRequest(
                id(values, "supplierId"), "Prepared with Mr. Buzz",
                List.of(new PurchaseOrderItemRequest(id(values, "productId"),
                        Answers.positive(values.get("quantity"), "quantity"),
                        Answers.positive(values.get("price"), "unit price"), null)),
                null, null), userId);
        return new AssistantReply.Link("Created " + order.poNumber(), "/purchase-orders/" + order.id());
    }
}
