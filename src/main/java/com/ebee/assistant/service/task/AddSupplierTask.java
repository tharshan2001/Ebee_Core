package com.ebee.assistant.service.task;

import com.ebee.assistant.dto.ActionPreview;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.common.enums.District;
import com.ebee.common.util.PhoneUtils;
import com.ebee.supplier.dto.SupplierRequest;
import com.ebee.supplier.dto.SupplierResponse;
import com.ebee.supplier.repository.SupplierRepository;
import com.ebee.supplier.service.SupplierService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Adds a supplier with the details needed to order from them. Email and the rest go on the Suppliers page. */
@Service
public class AddSupplierTask implements ChatTask {

    private final SupplierService supplierService;
    private final SupplierRepository supplierRepository;

    public AddSupplierTask(SupplierService supplierService, SupplierRepository supplierRepository) {
        this.supplierService = supplierService;
        this.supplierRepository = supplierRepository;
    }

    @Override
    public String type() {
        return "action-add-supplier";
    }

    @Override
    public List<Slot> slots() {
        return List.of(
                new Slot("name", "name", "What is the supplier's name?", List.of("name", "supplier name"), false, false),
                new Slot("phone", "phone number", "What is their phone number? Say \"skip\" if you don't know.",
                        List.of("phone", "phone number", "mobile"), false, true),
                new Slot("contact", "contact person", "Who is the contact person? Say \"skip\" if there isn't one.",
                        List.of("contact", "contact person", "contact name"), false, true),
                new Slot("address", "street address", "What is their street address?",
                        List.of("address", "street", "street address"), false, false),
                new Slot("city", "city", "Which city or town?", List.of("city", "town"), false, false),
                new Slot("district", "district", "Which district? Say \"skip\" if they are outside our districts.",
                        List.of("district"), false, true));
    }

    @Override
    public Map<String, String> read(String key, String answer, Map<String, String> values) {
        return switch (key) {
            case "name" -> Map.of(key, newName(answer));
            case "phone" -> Map.of(key, PhoneUtils.contactPhone(answer));
            case "district" -> Map.of(key, district(answer));
            case "city" -> Map.of(key, text(answer, 100, "city"));
            case "contact" -> Map.of(key, text(answer, 100, "contact person"));
            default -> Map.of(key, text(answer, 255, "street address"));
        };
    }

    private String newName(String answer) {
        String name = text(answer, 150, "name");
        if (supplierRepository.findFirstByNameIgnoreCase(name).isPresent()) {
            throw new IllegalArgumentException("A supplier named \"" + name + "\" already exists.");
        }
        return name;
    }

    private static String district(String answer) {
        return District.fromDisplayName(answer.strip().replaceAll("[.!]+$", "")).getDisplayName();
    }

    private static String text(String answer, int max, String what) {
        String value = answer.strip();
        if (value.length() < 2 || value.length() > max) {
            throw new IllegalArgumentException("The " + what + " needs 2 to " + max + " characters.");
        }
        return value;
    }

    @Override
    public Summary check(Map<String, String> values) {
        SupplierRequest request = request(values);
        List<ActionPreview.Line> lines = new ArrayList<>();
        lines.add(new ActionPreview.Line("Name", request.name()));
        add(lines, "Phone", request.phone());
        add(lines, "Contact", request.contactPerson());
        add(lines, "Address", request.addressLine1());
        add(lines, "City", request.city());
        add(lines, "District", request.district());
        return new Summary("New supplier", lines, "Email and other details can be added on the Suppliers page.",
                "Create supplier");
    }

    private static void add(List<ActionPreview.Line> lines, String label, String value) {
        if (value != null) {
            lines.add(new ActionPreview.Line(label, value));
        }
    }

    private SupplierRequest request(Map<String, String> values) {
        String phone = given(values, "phone");
        String district = given(values, "district");
        String contact = given(values, "contact");
        return new SupplierRequest(
                newName(values.getOrDefault("name", "")),
                contact == null ? null : text(contact, 100, "contact person"),
                null,
                phone == null ? null : PhoneUtils.contactPhone(phone),
                text(values.getOrDefault("address", ""), 255, "street address"),
                null,
                text(values.getOrDefault("city", ""), 100, "city"),
                null,
                district == null ? null : district(district),
                null);
    }

    private static String given(Map<String, String> values, String key) {
        String value = values.get(key);
        return value == null || value.isBlank() ? null : value.strip();
    }

    @Override
    public AssistantReply.Link execute(Map<String, String> values, UUID userId) {
        SupplierResponse created = supplierService.createSupplier(request(values));
        return new AssistantReply.Link("Created " + created.name(), "/suppliers");
    }
}
