package com.ebee.auth.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LoginDeviceServiceTest {

    private static final String CHROME_WIN = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36";
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final LoginDeviceService service = new LoginDeviceService(jdbc);
    private final UUID user = UUID.randomUUID();

    private void state(int knownDevices, int inserted) {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(knownDevices);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(inserted);
    }

    @Test
    void aFirstEverDeviceIsRecordedQuietly() {
        state(0, 1);
        assertThat(service.isNewDevice(user, CHROME_WIN, null)).isFalse();
    }

    @Test
    void aSecondDeviceWarns() {
        state(1, 1);
        assertThat(service.isNewDevice(user, CHROME_WIN, null)).isTrue();
    }

    @Test
    void aKnownDeviceDoesNotWarn() {
        state(2, 0);
        assertThat(service.isNewDevice(user, CHROME_WIN, null)).isFalse();
    }

    @Test
    void withoutABrowserNameThereIsNothingToCompare() {
        assertThat(service.isNewDevice(user, null, null)).isFalse();
    }

    @Test
    void devicesGetReadableNames() {
        assertThat(LoginDeviceService.label(CHROME_WIN)).isEqualTo("Chrome on Windows");
        assertThat(LoginDeviceService.label("Mozilla/5.0 (iPhone; CPU iPhone OS 17) Safari/604.1")).isEqualTo("Safari on iPhone");
    }

    @Test
    void anInstallIdAloneIsEnoughToTellPhonesApart() {
        state(1, 1);
        assertThat(service.isNewDevice(user, "okhttp/4.12", "install-2")).isTrue();
    }

    @Test
    void theInstallIdChangesTheFingerprint() {
        assertThat(LoginDeviceService.fingerprint("okhttp/4.12|a")).isNotEqualTo(LoginDeviceService.fingerprint("okhttp/4.12|b"));
    }
}
