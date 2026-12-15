package com.ebee.notification.sender.sms;

import com.ebee.notification.model.NotificationResult;
import com.ebee.notification.model.SmsRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LimitedSmsSenderTest {

    private final Map<String, Long> counts = new HashMap<>();
    private RichCommunicationSmsSender delegate;
    private StringRedisTemplate redis;
    private LimitedSmsSender sender;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        delegate = mock(RichCommunicationSmsSender.class);
        when(delegate.send(org.mockito.ArgumentMatchers.any()))
                .thenReturn(NotificationResult.builder().success(true).build());
        redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.increment(anyString())).thenAnswer(i -> counts.merge(i.getArgument(0), 1L, Long::sum));
        sender = new LimitedSmsSender(delegate, redis, new SmsLimitProperties(2, 3));
    }

    private SmsRequest to(String phone) {
        return SmsRequest.builder().phoneNumbers(List.of(phone)).message("x").build();
    }

    @Test
    void stopsAfterTheHourlyLimit() {
        assertTrue(sender.send(to("0771234567")).isSuccess());
        assertTrue(sender.send(to("0771234567")).isSuccess());
        assertFalse(sender.send(to("0771234567")).isSuccess());
        verify(delegate, times(2)).send(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void sameNumberInAnotherFormatSharesTheCount() {
        sender.send(to("0771234567"));
        sender.send(to("+94771234567"));
        assertFalse(sender.send(to("94771234567")).isSuccess());
    }

    @Test
    void otherNumbersAreNotAffected() {
        sender.send(to("0771234567"));
        sender.send(to("0771234567"));
        assertTrue(sender.send(to("0779999999")).isSuccess());
    }

    @Test
    void sendsNothingWhenRedisFails() {
        when(redis.opsForValue()).thenThrow(new IllegalStateException("down"));
        assertFalse(sender.send(to("0771234567")).isSuccess());
        verify(delegate, never()).send(org.mockito.ArgumentMatchers.any());
    }
}
