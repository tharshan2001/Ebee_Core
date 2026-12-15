package com.ebee.auth.security;

import com.ebee.auth.config.IpBlockProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IpBlockServiceTest {

    private static final String IP = "203.0.113.9";

    private final Map<String, Long> counts = new HashMap<>();
    private final Map<String, Long> blocks = new HashMap<>();
    private StringRedisTemplate redis;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.increment(anyString())).thenAnswer(i -> counts.merge(i.getArgument(0), 1L, Long::sum));
        when(redis.delete(anyString())).thenAnswer(i -> counts.remove(i.<String>getArgument(0)) != null);
        org.mockito.Mockito.doAnswer(i -> {
            blocks.put(i.getArgument(0), ((Duration) i.getArgument(2)).toSeconds());
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        when(redis.getExpire(anyString())).thenAnswer(i -> blocks.getOrDefault(i.<String>getArgument(0), -2L));
    }

    private IpBlockService service(boolean logOnly) {
        return new IpBlockService(redis, new IpBlockProperties(true, logOnly, 3, 60, 4, 2, null, List.of("198.51.100.1")));
    }

    @Test
    void blocksAfterEnoughStrikes() {
        IpBlockService s = service(false);
        s.rateLimited(IP);
        s.rateLimited(IP);
        assertEquals(0, s.blockedSeconds(IP));
        s.rateLimited(IP);
        assertEquals(15 * 60, s.blockedSeconds(IP));
    }

    @Test
    void repeatOffencesBlockLonger() {
        IpBlockService s = service(false);
        for (int i = 0; i < 3; i++) s.rateLimited(IP);
        assertEquals(15 * 60, s.blockedSeconds(IP));
        blocks.clear();
        for (int i = 0; i < 3; i++) s.rateLimited(IP);
        assertEquals(60 * 60, s.blockedSeconds(IP));
        blocks.clear();
        for (int i = 0; i < 3; i++) s.rateLimited(IP);
        assertEquals(1440 * 60, s.blockedSeconds(IP));
        blocks.clear();
        for (int i = 0; i < 3; i++) s.rateLimited(IP);
        assertEquals(1440 * 60, s.blockedSeconds(IP));
    }

    @Test
    void failedLoginsAndBadSignaturesHaveTheirOwnLimits() {
        IpBlockService s = service(false);
        s.badWebhookSignature(IP);
        s.badWebhookSignature(IP);
        assertTrue(s.blockedSeconds(IP) > 0);
        blocks.clear();
        for (int i = 0; i < 3; i++) s.failedLogin("203.0.113.10");
        assertEquals(0, s.blockedSeconds("203.0.113.10"));
        s.failedLogin("203.0.113.10");
        assertTrue(s.blockedSeconds("203.0.113.10") > 0);
    }

    @Test
    void privateLoopbackAndAllowlistedIpsAreNeverBlocked() {
        IpBlockService s = service(false);
        for (String ip : List.of("127.0.0.1", "10.0.0.5", "192.168.1.4", "198.51.100.1")) {
            for (int i = 0; i < 10; i++) s.rateLimited(ip);
            assertEquals(0, s.blockedSeconds(ip), ip);
        }
    }

    @Test
    void logOnlyModeBlocksNothing() {
        IpBlockService s = service(true);
        for (int i = 0; i < 10; i++) s.rateLimited(IP);
        assertEquals(0, s.blockedSeconds(IP));
        assertTrue(blocks.isEmpty());
    }
}
