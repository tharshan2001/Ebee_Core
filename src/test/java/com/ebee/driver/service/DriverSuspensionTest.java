package com.ebee.driver.service;

import com.ebee.audit.service.AuditLogService;
import com.ebee.common.security.SecurityService;
import com.ebee.driver.dto.AvailabilityRequest;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.notification.NotificationPort;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

@ExtendWith(MockitoExtension.class)
class DriverSuspensionTest {

    @Mock private DriverRepository driverRepository;
    @Mock private UserRepository userRepository;
    @Mock private NotificationPort notificationPort;
    @Mock private AuditLogService auditLogService;
    @Mock private SecurityService securityService;
    @Mock private com.ebee.auth.service.SessionService sessionService;
    @InjectMocks private DriverService driverService;

    private final User user = User.builder().id(UUID.randomUUID()).email("driver@ebee.lk")
            .build();

    private Driver driver(DriverAvailability availability, boolean asAdmin) {
        Driver driver = Driver.builder().id(UUID.randomUUID()).user(user).availability(availability).build();
        lenient().when(driverRepository.findById(driver.getId())).thenReturn(Optional.of(driver));
        lenient().when(driverRepository.save(any(Driver.class))).thenReturn(driver);
        lenient().when(securityService.isAdmin()).thenReturn(asAdmin);
        lenient().when(securityService.isCurrentUser(user.getId(), null)).thenReturn(!asAdmin);
        return driver;
    }

    @Test
    void aSuspendedDriverCannotLiftTheSuspension() {
        Driver driver = driver(DriverAvailability.SUSPENDED, false);

        assertThatThrownBy(() -> driverService.updateAvailability(driver.getId(),
                new AvailabilityRequest(DriverAvailability.AVAILABLE)))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(driver.getAvailability()).isEqualTo(DriverAvailability.SUSPENDED);
    }

    @Test
    void onTripIsNotSetByHand() {
        Driver driver = driver(DriverAvailability.AVAILABLE, false);

        assertThatThrownBy(() -> driverService.updateAvailability(driver.getId(),
                new AvailabilityRequest(DriverAvailability.ON_TRIP)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void suspendingEndsTheDriversSession() {
        Driver driver = driver(DriverAvailability.AVAILABLE, true);

        driverService.updateAvailability(driver.getId(), new AvailabilityRequest(DriverAvailability.SUSPENDED));

        org.mockito.Mockito.verify(sessionService).endAll(user.getId());
    }
}
