package com.ebee.notification.preference;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * The message types a person can switch. A template that is not listed here (sign-in codes, password
 * changes, order confirmed, cancelled, delivered, missed delivery, account status) is always sent.
 */
public enum PreferenceCategory {
    ORDER_PROGRESS(PreferenceOwner.CUSTOMER, "Order progress", "Packed and on its way.", true, true, true, "order-status-customer"),
    DELIVERY_ARRANGED(PreferenceOwner.CUSTOMER, "Delivery arranged", "When we plan the day for your order.", true, true, true, "delivery-assigned-customer"),
    OFFERS(PreferenceOwner.CUSTOMER, "Offers and news", "Now and then. You can stop these any time.", true, false, true),
    AGENT_NEW_ORDERS(PreferenceOwner.AGENT, "New orders from your customers", "When someone orders with your code.", true, true, true, "order-created-agent"),
    AGENT_ORDER_UPDATES(PreferenceOwner.AGENT, "Order updates", "Delivered or cancelled.", true, false, true, "order-status-agent", "order-cancelled-agent"),
    COMMISSION_ADDED(PreferenceOwner.AGENT, "Commission added", "When an order earns you commission.", true, false, true, "order-commission-calculated"),
    COMMISSION_UPDATES(PreferenceOwner.AGENT, "Commission updates", "When it is approved or paid.", true, true, true, "commission-status-changed"),
    AGENT_OFFERS(PreferenceOwner.AGENT, "Offers and news", "Now and then.", false, false, true),
    REMINDERS(PreferenceOwner.USER, "Reminders", "Coming up and due now.", true, false, true, "reminder-early", "reminder-due"),
    LOW_STOCK(PreferenceOwner.USER, "Running low", "When a product reaches its reorder level.", true, false, true, "low-stock-alert"),
    EXPIRING_STOCK(PreferenceOwner.USER, "Expiring stock", "A short list every Monday morning.", true, false, false, "expiring-stock"),
    SIGN_IN_ALERTS(PreferenceOwner.USER, "New sign-in alerts", "Only when you sign in from a device we have not seen.", true, true, true, "login-alert");

    private final PreferenceOwner owner;
    private final String label;
    private final String description;
    private final boolean defaultEmail;
    private final boolean defaultSms;
    private final boolean smsAvailable;
    private final List<String> templates;

    PreferenceCategory(PreferenceOwner owner, String label, String description, boolean defaultEmail,
                       boolean defaultSms, boolean smsAvailable, String... templates) {
        this.owner = owner;
        this.label = label;
        this.description = description;
        this.defaultEmail = defaultEmail;
        this.defaultSms = defaultSms;
        this.smsAvailable = smsAvailable;
        this.templates = List.of(templates);
    }

    public PreferenceOwner owner() { return owner; }
    public String label() { return label; }
    public String description() { return description; }
    public boolean defaultEmail() { return defaultEmail; }
    public boolean defaultSms() { return defaultSms; }
    public boolean smsAvailable() { return smsAvailable; }

    /** The category a template belongs to, or empty when that message is always sent. */
    public static Optional<PreferenceCategory> forTemplate(String templateName) {
        return Arrays.stream(values()).filter(c -> c.templates.contains(templateName)).findFirst();
    }

    public static List<PreferenceCategory> forOwner(PreferenceOwner owner) {
        return Arrays.stream(values()).filter(c -> c.owner == owner).toList();
    }

    /** The offers category for people who can get bulk messages. */
    public static Optional<PreferenceCategory> offersFor(PreferenceOwner owner) {
        return switch (owner) {
            case CUSTOMER -> Optional.of(OFFERS);
            case AGENT -> Optional.of(AGENT_OFFERS);
            case USER -> Optional.empty();
        };
    }
}
