package com.ebee.assistant.service;

import com.ebee.assistant.dto.AssistantReply;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * "Add a driver", "place an order": requests to create the records whose form is named from the words, as
 * {@link Changes} does. The first things Mr. Buzz could add are still found by search ({@link Forms}).
 */
final class NewRecords {

    private static final String ASKING = "^\\W*(?:(?:please|pls|can you|could you|i want to|i need to|i'd like to|let's|lets)\\s+)*";
    private static final String ARTICLES = "\\s+(?:(?:a|an|the|one|another|new)\\s+)*";
    private static final String CREATE = "(?:add|create|new|register|make|set up|record|schedule|place|prepare|raise)";
    /** "Add a driver to the trip" and "new order count" are about something else. */
    private static final String NOT_FOLLOWED_BY =
            "(?!\\s+(?:application|commission|payment|expense|location|report|invoice|status|note|count|list|today|"
                    + "image|photo|(?:to|from|on|in) (?:a|an|the|this|that) (?:trip|order))\\w*)";

    private static final String FILL = "Fill this in. You'll see a summary before anything is saved.";

    private record Offer(String form, String title, String text, Pattern asked) {
        Offer(String form, String title, Pattern asked) {
            this(form, title, FILL, asked);
        }
    }

    /** "Assign orders", "add order to it", "put these orders on the Monday trip": not placing a new order. */
    private static final Offer TRIP_ORDERS = new Offer("trip-orders", "Assign orders to a trip",
            "Pick the trip and the orders. You'll see a summary before anything is saved.",
            Pattern.compile(ASKING + "(?:assign\\s+(?:(?:an|the|some|more|these|those)\\s+)*orders?(?=\\s*[.!?]*$)"
                    + "|(?:assign|add|put|attach)\\s+(?:(?:an|the|some|more|these|those|new)\\s+)*orders?\\s+"
                    + "(?:to|on|onto|into)\\s+(?:it\\b|(?:(?:a|an|the|this|that|my)\\s+)?(?:[\\w-]+\\s+)?trip\\b))",
                    Pattern.CASE_INSENSITIVE));

    private static final List<Offer> OFFERS = List.of(
            // First: "add order to it" must not read as placing an order.
            TRIP_ORDERS,
            offer("purchase-order", "Create a purchase order", "purchase order"),
            offer("agent", "Add an agent", "agent"),
            offer("driver", "Add a driver", "driver"),
            offer("price-group", "Add a price group", "(?:price|customer) group"),
            offer("tax-rate", "Add a VAT rate", "(?:vat|tax) rate"),
            offer("bank-account", "Add a bank or cash account", "(?:bank|cash|money|payment|wallet) account"),
            offer("reminder", "Add a reminder", "reminder"),
            offer("variation-template", "Add a variation template", "variation template"),
            offer("stock-transfer", "Create a stock transfer", "stock transfer", "transfer (?:some )?stock"),
            offer("stock-adjustment", "Adjust stock", "(?:stock )?adjustment", "adjust (?:the )?stock"),
            offer("recipe", "Add a recipe", "recipe"),
            offer("production-run", "Record a production run", "production(?: run)?"),
            offer("combo", "Add a combo", "combo"),
            offer("trip", "Create a trip", "(?:delivery )?trip"),
            offer("order", "Place an order", "(?:(?:sales|customer) )?order"));

    private NewRecords() {
    }

    static Optional<AssistantReply> reply(String message) {
        return OFFERS.stream().filter(offer -> offer.asked().matcher(message).find()).findFirst()
                .map(offer -> AssistantReply.form(offer.title(), offer.text(), offer.form()));
    }

    private static Offer offer(String form, String title, String noun) {
        return new Offer(form, title,
                Pattern.compile(ASKING + CREATE + ARTICLES + noun + "\\b" + NOT_FOLLOWED_BY, Pattern.CASE_INSENSITIVE));
    }

    /** @param command words that ask on their own, such as "adjust stock" */
    private static Offer offer(String form, String title, String noun, String command) {
        return new Offer(form, title, Pattern.compile(
                ASKING + "(?:" + CREATE + ARTICLES + noun + "\\b" + NOT_FOLLOWED_BY + "|" + command + "\\b)",
                Pattern.CASE_INSENSITIVE));
    }
}
