package com.ebee.driver.service;

import com.ebee.audit.service.AuditLogService;
import com.ebee.common.security.SecurityService;
import com.ebee.common.util.PhoneUtils;
import com.ebee.driver.dto.AvailabilityRequest;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.notification.NotificationPort;
import com.ebee.notification.model.PushRequest;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DriverServiceTest {

    @Mock private DriverRepository driverRepository;
    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private NotificationPort notificationPort;
    @Mock private AuditLogService auditLogService;
    @Mock private SecurityService securityService;

    @Mock private com.ebee.auth.service.SessionService sessionService;

    @InjectMocks private DriverService driverService;

    @Test
    void updateAvailability_asAdmin_succeeds() {
        UUID driverId = UUID.randomUUID();
        UUID driverUserId = UUID.randomUUID();
        User driverUser = User.builder().id(driverUserId).email("driver@ebee.com").build();
        Driver driver = Driver.builder()
                .id(driverId)
                .user(driverUser)
                .availability(DriverAvailability.AVAILABLE)
                .build();
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));
        when(securityService.isAdmin()).thenReturn(true);
        when(driverRepository.save(any(Driver.class))).thenReturn(driver);

        AvailabilityRequest request = new AvailabilityRequest();
        request.setAvailability(DriverAvailability.OFFLINE);

        var response = driverService.updateAvailability(driverId, request);

        assertThat(response).isNotNull();
        verify(driverRepository).save(driver);
    }

    @Test
    void updateAvailability_asOwnDriver_succeeds() {
        UUID driverId = UUID.randomUUID();
        UUID driverUserId = UUID.randomUUID();
        User driverUser = User.builder().id(driverUserId).email("driver@ebee.com").build();
        Driver driver = Driver.builder()
                .id(driverId)
                .user(driverUser)
                .availability(DriverAvailability.AVAILABLE)
                .build();
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));
        when(securityService.isAdmin()).thenReturn(false);
        when(securityService.isCurrentUser(driverUserId, null)).thenReturn(true);
        when(driverRepository.save(any(Driver.class))).thenReturn(driver);

        AvailabilityRequest request = new AvailabilityRequest();
        request.setAvailability(DriverAvailability.OFFLINE);

        var response = driverService.updateAvailability(driverId, request);

        assertThat(response).isNotNull();
        verify(driverRepository).save(driver);
    }

    @Test
    void updateAvailability_asOtherDriver_throwsAccessDenied() {
        UUID driverId = UUID.randomUUID();
        UUID driverUserId = UUID.randomUUID();
        User driverUser = User.builder().id(driverUserId).email("driver@ebee.com").build();
        Driver driver = Driver.builder()
                .id(driverId)
                .user(driverUser)
                .availability(DriverAvailability.AVAILABLE)
                .build();
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));
        when(securityService.isAdmin()).thenReturn(false);
        when(securityService.isCurrentUser(driverUserId, null)).thenReturn(false);

        AvailabilityRequest request = new AvailabilityRequest();
        request.setAvailability(DriverAvailability.SUSPENDED);

        assertThatThrownBy(() -> driverService.updateAvailability(driverId, request))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("own availability");

        verify(driverRepository, never()).save(any(Driver.class));
    }

    @Test
    void updateAvailability_adminSuspendsDriverWithFcmToken_sendsPush() {
        UUID driverId = UUID.randomUUID();
        UUID driverUserId = UUID.randomUUID();
        User driverUser = User.builder().id(driverUserId).email("driver@ebee.com").build();
        Driver driver = Driver.builder()
                .id(driverId)
                .user(driverUser)
                .availability(DriverAvailability.AVAILABLE)
                .fcmToken("ExponentPushToken[suspend-test-123]")
                .build();
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));
        when(securityService.isAdmin()).thenReturn(true);
        when(driverRepository.save(any(Driver.class))).thenReturn(driver);

        AvailabilityRequest request = new AvailabilityRequest();
        request.setAvailability(DriverAvailability.SUSPENDED);

        driverService.updateAvailability(driverId, request);

        ArgumentCaptor<PushRequest> captor = ArgumentCaptor.forClass(PushRequest.class);
        verify(notificationPort).sendPush(captor.capture());
        PushRequest push = captor.getValue();
        assertThat(push.token()).isEqualTo("ExponentPushToken[suspend-test-123]");
        assertThat(push.title()).isEqualTo("Account Suspended");
        assertThat(push.data()).containsEntry("type", "driver_suspended");
    }

    @Test
    void updateAvailability_adminSuspendsDriverWithoutFcmToken_doesNotSendPush() {
        UUID driverId = UUID.randomUUID();
        UUID driverUserId = UUID.randomUUID();
        User driverUser = User.builder().id(driverUserId).email("driver@ebee.com").build();
        Driver driver = Driver.builder()
                .id(driverId)
                .user(driverUser)
                .availability(DriverAvailability.AVAILABLE)
                .fcmToken(null)
                .build();
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));
        when(securityService.isAdmin()).thenReturn(true);
        when(driverRepository.save(any(Driver.class))).thenReturn(driver);

        AvailabilityRequest request = new AvailabilityRequest();
        request.setAvailability(DriverAvailability.SUSPENDED);

        driverService.updateAvailability(driverId, request);

        verify(notificationPort, never()).sendPush(any());
    }

    @Test
    void updateAvailability_adminSetsOfflineWithFcmToken_doesNotSendPush() {
        UUID driverId = UUID.randomUUID();
        UUID driverUserId = UUID.randomUUID();
        User driverUser = User.builder().id(driverUserId).email("driver@ebee.com").build();
        Driver driver = Driver.builder()
                .id(driverId)
                .user(driverUser)
                .availability(DriverAvailability.AVAILABLE)
                .fcmToken("ExponentPushToken[test-token]")
                .build();
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));
        when(securityService.isAdmin()).thenReturn(true);
        when(driverRepository.save(any(Driver.class))).thenReturn(driver);

        AvailabilityRequest request = new AvailabilityRequest();
        request.setAvailability(DriverAvailability.OFFLINE);

        driverService.updateAvailability(driverId, request);

        verify(notificationPort, never()).sendPush(any());
    }

    @Test
    void anEmptyPhoneRemovesTheNumberAndALeftOutOneKeepsIt() {
        UUID driverId = UUID.randomUUID();
        User user = User.builder().id(UUID.randomUUID()).email("driver@ebee.com").phoneNumber("0771234567").build();
        Driver driver = Driver.builder().id(driverId).user(user).availability(DriverAvailability.AVAILABLE).build();
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));
        when(driverRepository.save(any(Driver.class))).thenReturn(driver);
        com.ebee.driver.dto.DriverRequest request = new com.ebee.driver.dto.DriverRequest();
        request.setEmail("driver@ebee.com");
        request.setFirstName("Ravi");
        request.setLastName("Kumar");

        driverService.updateDriver(driverId, request);
        assertThat(user.getPhoneNumber()).isEqualTo("0771234567");

        request.setPhoneNumber("");
        try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request)).isEmpty();
            driverService.updateDriver(driverId, request);
            assertThat(user.getPhoneNumber()).isNull();
            request.setPhoneNumber("123");
            assertThat(factory.getValidator().validate(request)).hasSize(1);
        }
    }
}
