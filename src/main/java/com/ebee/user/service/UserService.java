package com.ebee.user.service;

import com.ebee.auth.service.SessionService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.common.util.PasswordGenerator;
import com.ebee.common.util.EmailUtils;
import com.ebee.common.util.PhoneUtils;
import com.ebee.notification.NotificationPort;
import com.ebee.user.dto.UserProfileResponse;
import com.ebee.user.dto.UserRequest;
import com.ebee.user.dto.UserResponse;
import com.ebee.user.dto.UserUpdateRequest;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.enums.UserStatus;
import com.ebee.user.mapper.UserMapper;
import com.ebee.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final NotificationPort notificationPort;
    private final SecurityService securityService;
    private final SessionService sessionService;

    @Transactional
    public UserResponse createUser(UserRequest request) {
        if (!securityService.isSuperAdmin() && request.getRole() == RoleType.ADMIN) {
            throw new AccessDeniedException("Only super admin can create ADMIN users");
        }
        if (request.getRole() == RoleType.SUPER_ADMIN) {
            throw new AccessDeniedException("Cannot create SUPER_ADMIN users");
        }

        request.setPhoneNumber(PhoneUtils.normalize(request.getPhoneNumber()));
        request.setEmail(EmailUtils.normalize(request.getEmail()));
        if (userRepository.existsByEmail(request.getEmail())) {
            throw new IllegalArgumentException("Email already exists: " + request.getEmail());
        }

        String rawPassword = request.getPassword();
        if (rawPassword == null || rawPassword.isEmpty()) {
            rawPassword = PasswordGenerator.generate();
        }

        User user = userMapper.toEntity(request);
        user.setPassword(passwordEncoder.encode(rawPassword));
        user.setMustChangePassword(rawPassword != request.getPassword());
        if (request.getStatus() != null) {
            user.setStatus(request.getStatus());
        }

        User savedUser = userRepository.save(user);

        log.info("User created: {}", savedUser.getEmail());
        sendWelcomeNotification(savedUser, rawPassword);

        return userMapper.toResponse(savedUser);
    }

    private void sendWelcomeNotification(User user, String rawPassword) {
        try {
            String subject = "Welcome to Ebee!";
            Map<String, String> p = new HashMap<>();
            p.put("firstName", user.getFirstName());
            p.put("email", user.getEmail());
            notificationPort.notifyUser(user, subject, "user-welcome", p, Set.of());
        } catch (Exception e) {
            log.warn("Failed to send welcome notification to {}: {}", user.getEmail(), e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public UserResponse getUserById(UUID id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", id));
        assertMayManage(user);
        return userMapper.toResponse(user);
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getCurrentUserProfile(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));
        return userMapper.toProfileResponse(user);
    }

    @Transactional(readOnly = true)
    public List<UserResponse> getAllUsers() {
        List<User> users = userRepository.findAll();
        return userMapper.toResponseList(users);
    }

    @Transactional(readOnly = true)
    public List<UserResponse> getUsersByRole(RoleType role) {
        List<User> users = userRepository.findByRole(role);
        return userMapper.toResponseList(users);
    }

    @Transactional
    public UserResponse updateUser(UUID id, UserUpdateRequest request) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", id));
        assertMayManage(user);

        request.setPhoneNumber(PhoneUtils.normalize(request.getPhoneNumber()));
        boolean newEmail = !user.getEmail().equalsIgnoreCase(request.getEmail().trim());
        if (newEmail && userRepository.existsByEmailAndIdNot(request.getEmail(), id)) {
            throw new IllegalArgumentException("Email already exists: " + request.getEmail());
        }

        requireCurrentPasswordForOwnCredentials(user, request);
        if (newEmail) {
            user.setEmail(EmailUtils.normalize(request.getEmail()));
        }
        user.setFirstName(request.getFirstName());
        user.setLastName(request.getLastName());
        if (request.getPhoneNumber() != null) {
            user.setPhoneNumber(request.getPhoneNumber());
        }
        encodePasswordIfPresent(user, request.getPassword());

        User updatedUser = userRepository.save(user);
        return userMapper.toResponse(updatedUser);
    }

    @Transactional
    public void deleteUser(UUID id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", id));
        assertMayManage(user);
        // Only the super admin gets this far for an ADMIN (assertMayManage)
        if (user.getRole() == RoleType.SUPER_ADMIN) {
            throw new AccessDeniedException("Cannot deactivate the SUPER_ADMIN");
        }
        // Both, so that sign-in is refused and lists show the account as inactive
        user.setIsActive(false);
        user.setStatus(UserStatus.INACTIVE);
        userRepository.save(user);
    }

    @Transactional
    public UserResponse activateUser(UUID id) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("User", "id", id));
        assertMayManage(user);
        user.setStatus(UserStatus.ACTIVE);
        user.setIsActive(true);
        return userMapper.toResponse(userRepository.save(user));
    }

    private void assertMayManage(User user) {
        boolean adminAccount = user.getRole() == RoleType.ADMIN || user.getRole() == RoleType.SUPER_ADMIN;
        if (adminAccount && !securityService.isSuperAdmin()) {
            throw new AccessDeniedException("Only super admin can manage ADMIN and SUPER_ADMIN users");
        }
    }

    /** An open session alone must not be enough to take an account over. */
    private void requireCurrentPasswordForOwnCredentials(User user, UserUpdateRequest request) {
        if (!user.getId().equals(securityService.getCurrentUserId())) {
            return;
        }
        boolean newPassword = request.getPassword() != null && !request.getPassword().isEmpty();
        if (!newPassword && user.getEmail().equalsIgnoreCase(request.getEmail().trim())) {
            return;
        }
        if (request.getCurrentPassword() == null
                || !passwordEncoder.matches(request.getCurrentPassword(), user.getPassword())) {
            throw new IllegalArgumentException("Enter your current password to change your email or password");
        }
        if (newPassword) {
            user.setPasswordChangedAt(java.time.LocalDateTime.now());
        }
    }

    private void encodePasswordIfPresent(User user, String rawPassword) {
        if (rawPassword != null && !rawPassword.isEmpty()) {
            user.setPassword(passwordEncoder.encode(rawPassword));
            user.setMustChangePassword(false);
            sessionService.endAll(user.getId());
        }
    }
}
