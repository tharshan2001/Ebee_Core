package com.ebee.assistant.service;

import com.ebee.assistant.dto.AssistantReply;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Edit a supplier", "delete the category": a request to change something that exists. Read from the words, not
 * by search, because search by meaning can hardly tell adding, editing and deleting apart. As with {@link Forms},
 * this only names a form: the person picks the record, and the browser saves through the page's own endpoint.
 */
final class Changes {

    private static final Pattern REQUEST = Pattern.compile(
            "^\\W*(?:(?:please|pls|can you|could you|i want to|i need to|i'd like to|let's|lets)\\s+)*"
                    + "(edit|update|change|modify|rename|delete|remove|deactivate|disable|activate|reactivate|enable)\\s+"
                    + "(?:(?:a|an|the|this|that|my|our|one|existing)\\s+)*"
                    + "(product|supplier|customer|category|unit|location|expense)(?:'s|s)?\\b"
                    // "delete the product image" or "change customer payment" are about something else.
                    + "(?!\\s+(?:image|photo|picture|group|price list|order|payment|invoice|balance|due|dues|credit|"
                    + "stock|advance|ledger|rate|report|categor|sub|from|return|transfer)\\w*)",
            Pattern.CASE_INSENSITIVE);

    private static final Map<String, String> VERBS = Map.ofEntries(
            Map.entry("edit", "edit"), Map.entry("update", "edit"), Map.entry("change", "edit"),
            Map.entry("modify", "edit"), Map.entry("rename", "edit"), Map.entry("delete", "delete"),
            Map.entry("remove", "delete"), Map.entry("deactivate", "deactivate"), Map.entry("disable", "deactivate"),
            Map.entry("activate", "activate"), Map.entry("reactivate", "activate"), Map.entry("enable", "activate"));

    private record Offer(String form, String title, String text) {
    }

    private static final String EDIT = "Pick it, change what you need, and check the summary before saving.";
    private static final String CONFIRM = "Pick it and check the details. Nothing changes until you confirm.";

    private static final Map<String, Offer> OFFERS = Map.ofEntries(
            edit("product", "Edit a product"),
            confirm("product-delete", "Delete a product"),
            confirm("product-deactivate", "Deactivate a product"),
            confirm("product-activate", "Activate a product"),
            edit("supplier", "Edit a supplier"),
            confirm("supplier-deactivate", "Deactivate a supplier"),
            Map.entry("supplier-delete", new Offer("supplier-deactivate", "Deactivate a supplier",
                    "Suppliers can't be deleted, only deactivated. " + CONFIRM)),
            edit("customer", "Edit a customer"),
            edit("category", "Edit a category"),
            confirm("category-delete", "Delete a category"),
            edit("unit", "Edit a unit"),
            confirm("unit-delete", "Delete a unit"),
            edit("location", "Edit a location"),
            Map.entry("location-delete", new Offer("location-edit", "Edit a location",
                    "Locations can't be deleted. To switch one off, pick it and untick Active.")),
            Map.entry("location-deactivate", new Offer("location-edit", "Edit a location",
                    "Pick it and untick Active, then check the summary.")),
            Map.entry("location-activate", new Offer("location-edit", "Edit a location",
                    "Pick it and tick Active, then check the summary.")));

    private static final Map<String, String> REFUSALS = Map.of(
            "customer", "Customers can't be deleted or switched off in Ebee. I can edit their details.",
            "expense", "I can add an expense, but not change or remove one here. Use the Expenses page.",
            "supplier", "I can edit or deactivate a supplier, but not switch one back on.",
            "category", "I can edit or delete a category, but not switch one on or off.",
            "unit", "I can edit or delete a unit, but not switch one on or off.");

    private Changes() {
    }

    /** The reply to a request to change a record; empty when the message is not one. */
    static Optional<AssistantReply> reply(String message) {
        Matcher match = REQUEST.matcher(message);
        if (!match.find()) {
            return Optional.empty();
        }
        String verb = VERBS.get(match.group(1).toLowerCase(Locale.ROOT));
        String noun = match.group(2).toLowerCase(Locale.ROOT);
        Offer offer = OFFERS.get(noun + "-" + verb);
        if (offer != null) {
            return Optional.of(AssistantReply.form(offer.title(), offer.text(), offer.form()));
        }
        return Optional.ofNullable(REFUSALS.get(noun))
                .map(text -> AssistantReply.say(AssistantReply.Kind.PAGE, text, false, null, null));
    }

    private static Map.Entry<String, Offer> edit(String noun, String title) {
        return Map.entry(noun + "-edit", new Offer(noun + "-edit", title, EDIT));
    }

    private static Map.Entry<String, Offer> confirm(String form, String title) {
        return Map.entry(form, new Offer(form, title, CONFIRM));
    }
}
