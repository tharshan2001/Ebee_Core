package com.ebee.user.service;

import com.ebee.common.security.SecurityService;
import com.ebee.notification.NotificationPort;
import com.ebee.user.dto.UserUpdateRequest;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.mapper.UserMapper;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Changing your own sign-in details takes your password, not just an open session. */
@ExtendWith(MockitoExtension.class)
class OwnCredentialChangeTest {

    @Mock private UserRepository userRepository;
    @Mock private UserMapper userMapper;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private NotificationPort notificationPort;
    @Mock private SecurityService securityService;
    @Mock private com.ebee.auth.service.SessionService sessionService;
    @InjectMocks private UserService userService;

    private final UUID id = UUID.randomUUID();
    private final User user = User.builder().id(id).email("agent@ebee.lk").password("stored")
            .role(RoleType.AGENT).build();

    @BeforeEach
    void setUp() {
        lenient().when(userRepository.findById(id)).thenReturn(Optional.of(user));
        lenient().when(userRepository.save(user)).thenReturn(user);
        lenient().when(passwordEncoder.matches("Current1!", "stored")).thenReturn(true);
        lenient().when(passwordEncoder.encode("NewPassword1!")).thenReturn("encoded");
        lenient().when(securityService.getCurrentUserId()).thenReturn(id);
    }

    private UserUpdateRequest request(String email, String password, String currentPassword) {
        UserUpdateRequest request = new UserUpdateRequest();
        request.setEmail(email);
        request.setFirstName("Nimal");
        request.setLastName("Perera");
        request.setPassword(password);
        request.setCurrentPassword(currentPassword);
        return request;
    }

    private void assertRefused(UserUpdateRequest request) {
        assertThatThrownBy(() -> userService.updateUser(id, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("current password");
        verify(userRepository, never()).save(user);
    }

    @Test
    void newPasswordWithoutTheCurrentOneIsRefused() {
        assertRefused(request("agent@ebee.lk", "NewPassword1!", null));
    }

    @Test
    void newEmailWithAWrongCurrentPasswordIsRefused() {
        assertRefused(request("other@ebee.lk", null, "Wrong1!"));
    }

    @Test
    void theRightCurrentPasswordChangesItAndEndsOtherSessions() {
        userService.updateUser(id, request("agent@ebee.lk", "NewPassword1!", "Current1!"));

        assertThat(user.getPassword()).isEqualTo("encoded");
        org.mockito.Mockito.verify(sessionService).endAll(user.getId());
    }

    @Test
    void aNameChangeNeedsNoPassword() {
        userService.updateUser(id, request("agent@ebee.lk", null, null));

        assertThat(user.getFirstName()).isEqualTo("Nimal");
    }

    @Test
    void anAdminResettingSomeoneElseNeedsNoPassword() {
        lenient().when(securityService.getCurrentUserId()).thenReturn(UUID.randomUUID());

        userService.updateUser(id, request("agent@ebee.lk", "NewPassword1!", null));

        assertThat(user.getPassword()).isEqualTo("encoded");
    }
}
