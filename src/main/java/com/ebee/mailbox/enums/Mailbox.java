package com.ebee.mailbox.enums;

/** Which side of info@ebee.lk to read: mail it received, or mail it sent. */
public enum Mailbox {
    INBOX,
    SENT;

    public static Mailbox parse(String value) {
        if ("inbox".equalsIgnoreCase(value)) {
            return INBOX;
        }
        if ("sent".equalsIgnoreCase(value)) {
            return SENT;
        }
        throw new IllegalArgumentException("Choose the inbox or the sent mail");
    }
}
