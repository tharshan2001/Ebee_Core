package com.ebee.notification.sender.sms;

import com.ebee.common.util.PhoneUtils;
import com.ebee.notification.model.NotificationResult;
import com.ebee.notification.model.SmsRequest;
import com.ebee.notification.sender.SmsSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The one door every SMS goes through. However a message is triggered (sign-in code, password reset,
 * the admin test button, an order update), no single number gets more than a few an hour or a day.
 * Counts are in Redis, so they hold across restarts and instances. If Redis cannot be reached nothing
 * is sent: an unmetered SMS door is worse than a late code.
 */
@Primary
@Service
public class LimitedSmsSender implements SmsSender {

    private static final Logger log = LoggerFactory.getLogger(LimitedSmsSender.class);

    private final SmsSender delegate;
    private final StringRedisTemplate redis;
    private final SmsLimitProperties limits;

    public LimitedSmsSender(RichCommunicationSmsSender delegate, StringRedisTemplate redis, SmsLimitProperties limits) {
        this.delegate = delegate;
        this.redis = redis;
        this.limits = limits;
    }

    @Override
    public NotificationResult send(SmsRequest request) {
        List<String> allowed = new ArrayList<>();
        try {
            for (String phone : request.getPhoneNumbers()) {
                if (take(PhoneUtils.forSms(phone))) {
                    allowed.add(phone);
                } else {
                    log.warn("SMS to {} blocked: per-number limit reached", mask(phone));
                }
            }
        } catch (RuntimeException e) {
            log.error("SMS limit check failed, nothing sent: {}", e.getMessage());
            return failure("SMS not sent: limit check unavailable");
        }
        if (allowed.isEmpty()) {
            return failure("SMS not sent: too many messages to this number");
        }
        request.setPhoneNumbers(allowed);
        return delegate.send(request);
    }

    private boolean take(String number) {
        boolean hour = count("sms:n:h:" + number, Duration.ofHours(1)) <= limits.perNumberPerHour();
        boolean day = count("sms:n:d:" + number, Duration.ofDays(1)) <= limits.perNumberPerDay();
        return hour && day;
    }

    private long count(String key, Duration window) {
        Long n = redis.opsForValue().increment(key);
        if (n == null) {
            throw new IllegalStateException("no count");
        }
        if (n == 1) {
            redis.expire(key, window);
        }
        return n;
    }

    private static String mask(String phone) {
        return phone == null || phone.length() < 4 ? "****" : "****" + phone.substring(phone.length() - 3);
    }

    private static NotificationResult failure(String message) {
        return NotificationResult.builder().success(false).message(message).channel("SMS").build();
    }
}
