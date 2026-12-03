package com.ebee.assistant.service.task;

import com.ebee.assistant.dto.ActionPreview;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.category.dto.CategoryResponse;
import com.ebee.category.service.CategoryService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.repository.ProductRepository;
import com.ebee.product.service.ProductService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Adds a simple product. Pictures, packs and variations are added on the product page. */
@Service
public class AddProductTask implements ChatTask {

    private final ProductService productService;
    private final CategoryService categoryService;
    private final ProductRepository productRepository;

    public AddProductTask(ProductService productService, CategoryService categoryService,
                          ProductRepository productRepository) {
        this.productService = productService;
        this.categoryService = categoryService;
        this.productRepository = productRepository;
    }

    @Override
    public String type() {
        return "action-add-product";
    }

    @Override
    public List<Slot> slots() {
        return List.of(
                new Slot("name", "name", "What is the product called?", List.of("name", "called"), false, false),
                new Slot("category", "category", "Which category does it go in?", List.of("category"), false, false),
                new Slot("price", "selling price", "What is the selling price?", List.of("price", "selling price", "sell"), true, false),
                new Slot("cost", "cost price", "What does it cost you? Say \"skip\" if you don't know.",
                        List.of("cost", "cost price", "buying price"), true, true));
    }

    @Override
    public Map<String, String> read(String key, String answer, Map<String, String> values) {
        return switch (key) {
            case "name" -> {
                String name = answer.strip();
                if (name.length() < 2 || name.length() > 150) {
                    throw new IllegalArgumentException("Give a name between 2 and 150 characters.");
                }
                yield Map.of(key, name);
            }
            case "category" -> Map.of(key, category(answer));
            case "price" -> Map.of(key, Answers.positive(answer, "selling price").toPlainString());
            default -> Map.of(key, Answers.number(answer, "cost price").toPlainString());
        };
    }

    private String category(String typed) {
        List<String> names = categoryService.getAllCategories().stream()
                .filter(CategoryResponse::isActive).map(CategoryResponse::getName).toList();
        String wanted = typed.strip().toLowerCase(Locale.ROOT);
        List<String> matching = names.stream().filter(n -> n.toLowerCase(Locale.ROOT).contains(wanted)).toList();
        if (matching.isEmpty()) {
            throw new IllegalArgumentException(names.isEmpty()
                    ? "There are no categories yet. Add one on the Categories page first."
                    : "There's no category \"" + typed.strip() + "\". Choose one of: "
                            + String.join(", ", names.stream().limit(12).toList()) + ".");
        }
        return Answers.pick(typed, matching, name -> name, "category");
    }

    @Override
    public Summary check(Map<String, String> values) {
        String name = values.getOrDefault("name", "");
        read("name", name, values);
        String category = category(values.getOrDefault("category", ""));
        BigDecimal price = Answers.positive(values.getOrDefault("price", ""), "selling price");
        BigDecimal cost = cost(values);
        List<ActionPreview.Line> lines = new ArrayList<>();
        lines.add(new ActionPreview.Line("Name", name.strip()));
        lines.add(new ActionPreview.Line("Category", category));
        lines.add(new ActionPreview.Line("Selling price", Answers.money(price)));
        lines.add(new ActionPreview.Line("Cost price", Answers.money(cost)));
        String note = productRepository.findByNameIgnoreCase(name.strip()).isEmpty()
                ? "No stock is added. Pictures and packs can be added on the product page."
                : "A product with this name already exists.";
        return new Summary("New product", lines, note, "Create product");
    }

    private static BigDecimal cost(Map<String, String> values) {
        String cost = values.getOrDefault("cost", "");
        return cost.isBlank() ? BigDecimal.ZERO : Answers.number(cost, "cost price");
    }

    @Override
    public AssistantReply.Link execute(Map<String, String> values, UUID userId) {
        ProductRequest request = new ProductRequest();
        request.setName(values.get("name").strip());
        request.setCategory(category(values.get("category")));
        request.setPrice(Answers.positive(values.get("price"), "selling price"));
        request.setCostPrice(cost(values));
        ProductResponse created = productService.createProduct(request);
        return new AssistantReply.Link("Created " + created.getName() + " (" + created.getItemCode() + ")",
                "/products/" + created.getId());
    }
}
