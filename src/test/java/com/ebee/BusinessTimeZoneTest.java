package com.ebee;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessTimeZoneTest {

    @Test
    void businessZoneIsSriLanka() {
        // Asia/Colombo is UTC+5:30 with no daylight saving, so the offset is the same all year.
        assertThat(ZoneId.of(EbeeApplication.BUSINESS_ZONE).getRules()
                .getOffset(java.time.Instant.parse("2026-12-10T00:00:00Z")).getTotalSeconds()).isEqualTo(5 * 3600 + 1800);
    }
}
