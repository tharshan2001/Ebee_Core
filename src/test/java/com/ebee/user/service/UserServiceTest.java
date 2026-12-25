package com.ebee.user.service;

import com.ebee.common.security.SecurityService;
import com.ebee.notification.NotificationPort;
import com.ebee.user.dto.UserUpdateRequest;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.enums.UserStatus;
import com.ebee.user.mapper.UserMapper;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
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
class UserServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private UserMapper userMapper;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private NotificationPort notificationPort;
    @Mock private SecurityService securityService;

    @Mock private com.ebee.auth.service.SessionService sessionService;

    @InjectMocks private UserService userService;

    private final UUID id = UUID.randomUUID();

    @ParameterizedTest
    @EnumSource(value = RoleType.class, names = {"ADMIN", "SUPER_ADMIN"})
    void admin_cannotReadChangeDeactivateOrActivateAdminAccounts(RoleType target) {
        User user = existing(target);
        when(securityService.isSuperAdmin()).thenReturn(false);
        UserUpdateRequest request = new UserUpdateRequest();
        request.setEmail("taken-over@example.com");
        request.setPassword("NewPassword1!");

        assertThatThrownBy(() -> userService.getUserById(id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> userService.updateUser(id, request)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> userService.deleteUser(id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> userService.activateUser(id)).isInstanceOf(AccessDeniedException.class);

        verify(passwordEncoder, never()).encode(any());
        verify(userRepository, never()).save(user);
    }

    @ParameterizedTest
    @EnumSource(value = RoleType.class, names = {"AGENT", "DRIVER"})
    void admin_canStillDeactivateAgentsAndDrivers(RoleType target) {
        User user = existing(target);

        userService.deleteUser(id);

        verify(userRepository).save(user);
    }

    @Test
    void superAdmin_canDeactivateAnAdmin() {
        User user = existing(RoleType.ADMIN);
        when(securityService.isSuperAdmin()).thenReturn(true);

        userService.deleteUser(id);

        assertThat(user.getIsActive()).isFalse();
        assertThat(user.getStatus()).isEqualTo(UserStatus.INACTIVE);
        verify(userRepository).save(user);
    }

    @Test
    void superAdmin_cannotBeDeactivated() {
        User user = existing(RoleType.SUPER_ADMIN);
        when(securityService.isSuperAdmin()).thenReturn(true);

        assertThatThrownBy(() -> userService.deleteUser(id)).isInstanceOf(AccessDeniedException.class);

        verify(userRepository, never()).save(user);
    }

    @ParameterizedTest
    @EnumSource(value = RoleType.class, names = {"ADMIN", "SUPER_ADMIN"})
    void superAdmin_canManageAdminAccounts(RoleType target) {
        User user = existing(target);
        when(securityService.isSuperAdmin()).thenReturn(true);

        userService.activateUser(id);

        verify(userRepository).save(user);
    }

    private User existing(RoleType role) {
        User user = new User();
        user.setRole(role);
        user.setEmail("someone@example.com");
        when(userRepository.findById(id)).thenReturn(Optional.of(user));
        return user;
    }
}
