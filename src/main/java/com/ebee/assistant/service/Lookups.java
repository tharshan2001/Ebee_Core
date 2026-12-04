package com.ebee.assistant.service;

import com.ebee.assistant.dto.AssistantReply;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * "Get Sutharshan's complete details", "I want one customer's details": a request to read one record. As with
 * {@link Changes}, this only names a view and what to search for. The browser finds the record and shows it
 * through the page's own endpoints with the admin's sign-in, so nothing about a person reaches the model.
 */
final class Lookups {

    private static final Pattern DETAILS = Pattern.compile("\\b(details?|info|information|profile)\\b");
    /** Without a word like "details", only these ask for one record: "find customer Nimal". */
    private static final Pattern SEARCHING = Pattern.compile("\\b(find|search|look ?up|pull up)\\b");
    private static final Pattern NOT_A_LOOKUP = Pattern.compile(
            "^\\W*(how|why|where|when|explain|show me how)\\b|\\b(add|create|new|register|edit|update|change|modify|"
                    + "rename|delete|remove|deactivate|activate|assign|import|export)\\b");
    private static final int LONGEST_NAME = 4;

    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("customer", "customer"), Map.entry("customers", "customer"), Map.entry("shop", "customer"),
            Map.entry("supplier", "supplier"), Map.entry("suppliers", "supplier"), Map.entry("vendor", "supplier"),
            Map.entry("agent", "agent"), Map.entry("agents", "agent"), Map.entry("driver", "driver"),
            Map.entry("drivers", "driver"), Map.entry("product", "product"), Map.entry("products", "product"),
            Map.entry("item", "product"));

    /** Words around the name that are not part of it. */
    private static final Set<String> FILLER = Set.of(
            "hi", "hey", "please", "pls", "can", "could", "would", "you", "i", "id", "wanna", "want", "need", "like",
            "to", "let", "me", "get", "show", "find", "give", "see", "view", "open", "check", "fetch", "search", "look",
            "lookup", "up", "pull", "tell", "the", "a", "an", "one", "some", "any", "complete", "full", "all", "whole",
            "more", "of", "for", "about", "on", "my", "our", "particular", "specific", "details", "detail", "info",
            "information", "profile", "contact", "record", "data", "with", "name", "named", "called", "is", "are",
            "what", "who", "his", "her", "their", "mr", "mrs");

    /** Questions about these have their own answers or pages; the word is not somebody's name. */
    private static final Set<String> NOT_NAMES = Set.of(
            "sales", "sale", "order", "orders", "stock", "today", "yesterday", "month", "week", "payment", "payments",
            "invoice", "report", "reports", "account", "accounts", "company", "business", "trip", "trips", "expense",
            "expenses", "commission", "commissions", "category", "unit", "location", "delivery", "settings",
            "password", "page", "screen", "app", "ebee", "tax", "vat", "ledger", "balance", "purchase", "bank", "this",
            "that", "it", "how", "your", "yourself");

    private Lookups() {
    }

    static Optional<AssistantReply> reply(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        boolean detailed = DETAILS.matcher(lower).find();
        if ((!detailed && !SEARCHING.matcher(lower).find()) || NOT_A_LOOKUP.matcher(lower).find()) {
            return Optional.empty();
        }
        String type = null;
        List<String> name = new ArrayList<>();
        for (String raw : message.split("[\\s,.?!:;\"()]+")) {
            String word = raw.replaceFirst("(?i)['’]s$", "");
            String key = word.toLowerCase(Locale.ROOT).replaceAll("['’]", "");
            if (key.isEmpty() || FILLER.contains(key)) {
                continue;
            }
            if (TYPES.containsKey(key)) {
                type = TYPES.get(key);
            } else if (NOT_NAMES.contains(key) || key.matches(".*\\d{5,}.*")) {
                // Figures, or a phone or order number, which are looked up directly.
                return Optional.empty();
            } else {
                name.add(word);
            }
        }
        if (name.size() > LONGEST_NAME || (type == null && (name.isEmpty() || !detailed))) {
            return Optional.empty();
        }
        String query = String.join(" ", name);
        String what = type == null ? "record" : type;
        String text = query.isEmpty() ? "Which " + what + "? Search for it below."
                : "Looking for “" + query + "” in Ebee.";
        String title = type == null ? "Find details"
                : Character.toUpperCase(type.charAt(0)) + type.substring(1) + " details";
        return Optional.of(AssistantReply.lookup(title, text, (type == null ? "find" : type) + "-view", query));
    }
}
