package com.ebee.driver.service;

import com.ebee.driver.dto.DriverLocationRequest;
import com.ebee.driver.dto.DriverLocationResponse;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.user.entity.User;
import com.ebee.user.service.UserLookupService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DriverLocationServiceTest {

    private final UUID driverId = UUID.randomUUID();
    private final Map<String, String> redis = new HashMap<>();
    private final SimpMessagingTemplate messaging = mock(SimpMessagingTemplate.class);
    private final DriverRepository drivers = mock(DriverRepository.class);
    private DriverLocationService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenAnswer(call -> {
            String key = call.getArgument(0);
            return key.contains("ratelimit") ? null : redis.get(key);
        });
        when(values.increment(anyString())).thenReturn(1L);
        doAnswer(call -> redis.put(call.getArgument(0), call.getArgument(1)))
                .when(values).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
        when(template.delete(anyString())).thenAnswer(call -> redis.remove((String) call.getArgument(0)) != null);
        service = new DriverLocationService(template, messaging,
                new ObjectMapper().registerModule(new JavaTimeModule()), drivers, mock(UserLookupService.class));
        driver(DriverAvailability.ON_TRIP);
    }

    private void driver(DriverAvailability availability) {
        when(drivers.findById(driverId)).thenReturn(Optional.of(Driver.builder()
                .id(driverId).availability(availability).user(User.builder().build()).build()));
    }

    private DriverLocationResponse send(double latitude, Long ageSeconds) {
        return service.updateLocation(driverId, "Kamal Perera",
                new DriverLocationRequest(latitude, 80.0, 5f, null, null, ageSeconds));
    }

    private void broadcasts(int count) {
        verify(messaging, times(count)).convertAndSend(eq("/topic/driver-locations"), any(Object.class));
    }

    @Test
    void aNewPointIsStoredAndBroadcastOnce() {
        send(9.7, null);

        assertThat(service.getLocation(driverId)).get()
                .extracting(DriverLocationResponse::latitude, DriverLocationResponse::driverName)
                .containsExactly(9.7, "Kamal Perera");
        broadcasts(1);
    }

    @Test
    void aHeldBackPointDoesNotMoveTheDriverBackwards() {
        send(9.7, null);

        send(9.1, 60L);

        assertThat(service.getLocation(driverId).orElseThrow().latitude()).isEqualTo(9.7);
        broadcasts(1);
    }

    @Test
    void aHeldBackPointCarriesItsAge() {
        assertThat(send(9.7, 120L).ageSeconds()).isBetween(119L, 125L);
    }

    @Test
    void aPointOlderThanThePositionsLifetimeIsNotShown() {
        send(9.7, 3600L);

        assertThat(service.getLocation(driverId)).isEmpty();
        verify(messaging, never()).convertAndSend(anyString(), any(Object.class));
    }

    @Test
    void aSuspendedDriverIsRefusedAndRemovedFromTheMap() {
        send(9.7, null);
        driver(DriverAvailability.SUSPENDED);

        assertThatThrownBy(() -> send(9.8, null)).isInstanceOf(AccessDeniedException.class);

        assertThat(service.getLocation(driverId)).isEmpty();
    }
}
