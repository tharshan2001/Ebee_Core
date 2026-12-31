package com.ebee.assistant.service.task;

import com.ebee.assistant.dto.ActionPreview;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.common.enums.District;
import com.ebee.common.util.PhoneUtils;
import com.ebee.customer.dto.AddressRequest;
import com.ebee.customer.dto.CustomerRequest;
import com.ebee.customer.dto.CustomerResponse;
import com.ebee.customer.repository.CustomerRepository;
import com.ebee.customer.service.CustomerService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Adds a customer with a name, phone and address. Email, credit limit and the rest are added on the
 * customer page. Like that page, creating one sends the customer a welcome message.
 */
@Service
public class AddCustomerTask implements ChatTask {

    private static final Pattern PHONE = Pattern.compile("0\\d{9}");

    private final CustomerService customerService;
    private final CustomerRepository customerRepository;

    public AddCustomerTask(CustomerService customerService, CustomerRepository customerRepository) {
        this.customerService = customerService;
        this.customerRepository = customerRepository;
    }

    @Override
    public String type() {
        return "action-add-customer";
    }

    @Override
    public List<Slot> slots() {
        return List.of(
                new Slot("name", "name", "What is the customer's name?", List.of("name"), false, false),
                new Slot("phone", "phone number", "What is their phone number?", List.of("phone", "phone number", "mobile"), false, false),
                new Slot("district", "district", "Which district are they in?", List.of("district"), false, false),
                new Slot("city", "city", "Which city or town? Say \"skip\" if you don't know.", List.of("city", "town"), false, true),
                new Slot("street", "street", "What is the street address? Say \"skip\" if you don't know.", List.of("street", "address"), false, true));
    }

    @Override
    public Map<String, String> read(String key, String answer, Map<String, String> values) {
        return switch (key) {
            case "name" -> Map.of(key, name(answer));
            case "phone" -> Map.of(key, newPhone(answer));
            case "district" -> Map.of(key, District.fromDisplayName(answer.strip().replaceAll("[.!]+$", "")).getDisplayName());
            case "city" -> Map.of(key, text(answer, 100, "city"));
            default -> Map.of(key, text(answer, 255, "street address"));
        };
    }

    private static String name(String answer) {
        String name = answer.strip().replaceAll("\\s+", " ");
        if (name.isEmpty()) {
            throw new IllegalArgumentException("I need the customer's name.");
        }
        return text(name, 120, "name");
    }

    private String newPhone(String answer) {
        String phone = PhoneUtils.normalize(answer);
        if (phone == null || !PHONE.matcher(phone).matches()) {
            throw new IllegalArgumentException("A phone number needs 10 digits starting with 0, such as 0771234567.");
        }
        if (customerRepository.existsByPhoneNumber(phone)) {
            throw new IllegalArgumentException("There is already a customer with the number " + phone + ".");
        }
        return phone;
    }

    private static String text(String answer, int max, String what) {
        String value = answer.strip();
        if (value.length() > max) {
            throw new IllegalArgumentException("That " + what + " is too long.");
        }
        return value;
    }

    @Override
    public Summary check(Map<String, String> values) {
        String name = name(values.getOrDefault("name", ""));
        String phone = newPhone(values.getOrDefault("phone", ""));
        String district = District.fromDisplayName(values.getOrDefault("district", "")).getDisplayName();
        List<ActionPreview.Line> lines = new ArrayList<>();
        lines.add(new ActionPreview.Line("Name", name));
        lines.add(new ActionPreview.Line("Phone", phone));
        lines.add(new ActionPreview.Line("District", district));
        addIfGiven(lines, "City", values.get("city"));
        addIfGiven(lines, "Street", values.get("street"));
        return new Summary("New customer", lines,
                "Creating this sends the customer a welcome message.", "Create customer");
    }

    private static void addIfGiven(List<ActionPreview.Line> lines, String label, String value) {
        if (value != null && !value.isBlank()) {
            lines.add(new ActionPreview.Line(label, value.strip()));
        }
    }

    @Override
    public AssistantReply.Link execute(Map<String, String> values, UUID userId) {
        String[] name = name(values.get("name")).split(" ", 2);
        AddressRequest address = new AddressRequest();
        address.setDistrict(District.fromDisplayName(values.get("district")).getDisplayName());
        address.setCity(blankToNull(values.get("city")));
        address.setStreet(blankToNull(values.get("street")));
        CustomerRequest request = new CustomerRequest();
        request.setFirstName(name[0]);
        request.setLastName(name.length > 1 ? name[1] : "");
        request.setPhoneNumber(newPhone(values.get("phone")));
        request.setAddress(address);
        CustomerResponse created = customerService.createCustomer(request);
        return new AssistantReply.Link(("Created " + created.getFirstName() + " " + created.getLastName()).strip(),
                "/customers/" + created.getId());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
