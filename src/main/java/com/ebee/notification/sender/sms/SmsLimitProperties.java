package com.ebee.notification.sender.sms;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Caps on SMS sent to any one number. Every SMS costs money and can be used to spam a person. */
@ConfigurationProperties(prefix = "sms-limits")
public record SmsLimitProperties(Integer perNumberPerHour, Integer perNumberPerDay) {

    public SmsLimitProperties {
        perNumberPerHour = perNumberPerHour != null ? perNumberPerHour : 5;
        perNumberPerDay = perNumberPerDay != null ? perNumberPerDay : 15;
    }
}
