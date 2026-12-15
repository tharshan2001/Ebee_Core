package com.ebee.notification.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "notification")
public class NotificationProperties {

    private Sms sms = new Sms();
    private Mail mail = new Mail();

    @Data
    public static class Sms {
        private String apiBaseUrl;
        private String username;
        private String password;
        private String authString;
        private String defaultMask;
        private String defaultCampaign;
    }

    /** What the shared email layout and the buttons point to. */
    @Data
    public static class Mail {
        private String supportEmail = "info@ebee.lk";
        private String supportPhone = "";
        private String assetsBaseUrl = "https://ebee.lk/api/mail-assets";
        private String apiBaseUrl = "https://ebee.lk/api";
        private String shopUrl = "https://buy.ebee.lk";
        private String agentUrl = "https://agent.ebee.lk";
        private String signInUrl = "https://admin.ebee.lk";
        private String address = "Ebee, Sri Lanka";
    }
}
