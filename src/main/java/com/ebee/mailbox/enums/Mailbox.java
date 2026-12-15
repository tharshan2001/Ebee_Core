package com.ebee.mailbox.enums;

/** Which side of info@ebee.lk to read: mail it received, mail it sent, or mail the system sent by itself. */
public enum Mailbox {
    INBOX,
    SENT,
    SYSTEM;

    public static Mailbox parse(String value) {
        if ("inbox".equalsIgnoreCase(value)) {
            return INBOX;
        }
        if ("sent".equalsIgnoreCase(value)) {
            return SENT;
        }
        if ("system".equalsIgnoreCase(value)) {
            return SYSTEM;
        }
        throw new IllegalArgumentException("Choose the inbox or the sent mail");
    }
}
