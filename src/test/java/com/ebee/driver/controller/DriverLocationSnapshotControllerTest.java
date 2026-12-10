package com.ebee.driver.controller;

import com.ebee.driver.dto.DriverLocationResponse;
import com.ebee.driver.service.DriverLocationService;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DriverLocationSnapshotControllerTest {

    private final DriverLocationService service = mock(DriverLocationService.class);
    private final DriverLocationSnapshotController controller = new DriverLocationSnapshotController(service);

    private List<DriverLocationResponse> snapshotFor(String role) {
        return controller.requestSnapshot(new UsernamePasswordAuthenticationToken(
                "someone@ebee.lk", null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void onlyAdminsGetEveryonesPositions() {
        when(service.getActiveLocations()).thenReturn(List.of(new DriverLocationResponse(
                UUID.randomUUID(), "Kamal", null, 9.7, 80.0, null, null, null, Instant.now(), 1, 0)));

        assertThat(snapshotFor("ADMIN")).hasSize(1);
        assertThat(snapshotFor("SUPER_ADMIN")).hasSize(1);
        assertThat(snapshotFor("AGENT")).isEmpty();
        assertThat(snapshotFor("DRIVER")).isEmpty();
        assertThat(controller.requestSnapshot(null)).isEmpty();
    }
}
