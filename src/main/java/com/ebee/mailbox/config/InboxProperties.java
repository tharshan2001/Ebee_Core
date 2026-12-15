package com.ebee.mailbox.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The mailbox that mail for {@code address} is forwarded to, read over IMAP. Mail sent from {@code address}
 * through the mail relay is also saved into {@code sentFolder} so the Outbox can show it.
 */
@ConfigurationProperties(prefix = "app.inbox")
public record InboxProperties(String host, int port, boolean ssl, String username, String password, String address,
                              String sentFolder) {

    public InboxProperties {
        if (sentFolder == null || sentFolder.isBlank()) {
            sentFolder = "[Gmail]/Sent Mail";
        }
    }

    public boolean configured() {
        return username != null && !username.isBlank() && password != null && !password.isBlank();
    }

    @Override
    public String toString() {
        return "InboxProperties[host=" + host + ", port=" + port + ", address=" + address + "]";
    }
}
