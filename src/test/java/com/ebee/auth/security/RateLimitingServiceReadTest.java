package com.ebee.auth.security;

import com.ebee.auth.config.RateLimitingProperties;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitingServiceReadTest {

    @Test
    void allows600ReadsAMinuteFromOneIpWhenNothingIsSet() {
        assertThat(readsAllowed(null)).isEqualTo(600);
    }

    @Test
    void theLimitCanBeSet() {
        assertThat(readsAllowed(new RateLimitingProperties.Read(700, 1))).isEqualTo(700);
    }

    private int readsAllowed(RateLimitingProperties.Read read) {
        var service = new RateLimitingService(new RateLimitingProperties(null, null, null, read, null));
        int allowed = 0;
        while (allowed < 1000 && service.isReadAllowed("203.0.113.1")) allowed++;
        assertThat(service.isReadAllowed("203.0.113.2")).isTrue();
        return allowed;
    }
}
