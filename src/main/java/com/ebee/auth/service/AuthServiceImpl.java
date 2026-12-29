package com.ebee.auth.service;

import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.auth.dto.AuthResponse;
import com.ebee.auth.dto.LoginRequest;
import com.ebee.auth.dto.RegisterRequest;
import com.ebee.auth.event.PasswordChangedEvent;
import com.ebee.auth.security.UserPrincipal;
import com.ebee.auth.security.RateLimitingService;
import com.ebee.common.exception.RateLimitException;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.util.PhoneUtils;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import org.springframework.security.access.AccessDeniedException;
import com.ebee.notification.NotificationPort;
import com.ebee.user.dto.UserRequest;
import com.ebee.user.dto.UserResponse;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.enums.UserStatus;
import com.ebee.user.repository.UserRepository;
import com.ebee.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final NotificationPort notificationPort;
    private final OtpService otpService;
    private final DriverRepository driverRepository;
    private final com.ebee.agent.repository.AgentRepository agentRepository;
    private final AuditLogService auditLogService;
    private final RateLimitingService rateLimitingService;
    private final IpWhitelistService ipWhitelistService;
    private final ApplicationEventPublisher eventPublisher;
    private final LoginDeviceService loginDeviceService;
    private final SessionService sessionService;

    @Override
    public AuthResponse login(LoginRequest request, String clientIp) {
        return login(request, clientIp, null, null);
    }

    @Override
    public AuthResponse login(LoginRequest request, String clientIp, String userAgent, String deviceId) {
        String email = request.getEmail();
        String account = email.trim().toLowerCase(java.util.Locale.ROOT);
        // Per address, so someone else's wrong guesses do not lock the owner out of their own account.
        String loginKey = "login:" + account + "|" + clientIp;

        if (!rateLimitingService.isLoginAllowed(loginKey) || rateLimitingService.isLoginFlooded(account)) {
            log.warn("Login rate limit exceeded for: {}", email);
            throw new IllegalStateException("Too many attempts. Try again later.");
        }

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(email, request.getPassword()));
        } catch (InternalAuthenticationServiceException e) {
            if (e.getCause() instanceof DisabledException) {
                throw refusalOfBlocked(email, request.getPassword());
            }
            throw e;
        }

        rateLimitingService.resetLoginAttempts(loginKey);

        User user = ((UserPrincipal) authentication.getPrincipal()).getUser();

        if (request.getRole() != null && user.getRole() != request.getRole()) {
            throw new AccessDeniedException("Invalid role for login: expected " + request.getRole()
                    + " but user has role " + user.getRole());
        }

        java.util.Optional<Driver> driverOpt = null;
        if (user.getRole() == RoleType.DRIVER) {
            driverOpt = driverRepository.findByUserId(user.getId());
            driverOpt.filter(d -> d.getAvailability() == DriverAvailability.SUSPENDED)
                    .ifPresent(d -> { throw new IllegalStateException("Your account is suspended"); });
        }

        if (user.getRole() == RoleType.ADMIN || user.getRole() == RoleType.SUPER_ADMIN) {
            if (!ipWhitelistService.isAllowed(user, clientIp)) {
                log.warn("Login blocked by IP whitelist: user={} role={} ip={}", email, user.getRole(), clientIp);
                throw new AccessDeniedException("IP is not whitelisted. Your IP: " + clientIp);
            }
        }

        SecurityContextHolder.getContext().setAuthentication(authentication);

        String refreshToken = jwtService.generateRefreshToken(authentication);
        UUID sessionId = sessionService.start(user.getId(), refreshToken, jwtService.getExpirationDate(refreshToken));
        String token = jwtService.generateToken(authentication, sessionId);

        sendLoginAlert(user, userAgent, deviceId);

        auditLogService.record(AuditAction.LOGIN, "User", user.getId(),
                "User " + user.getEmail() + " logged in as " + user.getRole());

        return AuthResponse.builder()
                .token(token)
                .refreshToken(refreshToken)
                .userId(user.getId())
                .email(user.getEmail())
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .role(user.getRole())
                .mustChangePassword(user.getMustChangePassword())
                .expiresAt(jwtService.getExpirationDate(token))
                .driverId(driverOpt != null ? driverOpt.map(Driver::getId).orElse(null) : null)
                .licenseNumber(driverOpt != null ? driverOpt.map(Driver::getLicenseNumber).orElse(null) : null)
                .driverAvailability(driverOpt != null ? driverOpt.map(d -> d.getAvailability().name()).orElse(null) : null)
                .build();
    }

    /** Only someone who knows the password hears that the account is blocked. */
    private AuthenticationException refusalOfBlocked(String email, String password) {
        boolean theirs = userRepository.findByEmail(email)
                .filter(user -> passwordEncoder.matches(password, user.getPassword())).isPresent();
        return theirs ? new DisabledException("User account is not active") : new BadCredentialsException("Bad credentials");
    }

    /** Only a device the person has not used before is worth an alert. */
    private void sendLoginAlert(User user, String userAgent, String deviceId) {
        try {
            // Always remembered, so switching alerts on later does not flag everyday devices as new.
            boolean newDevice = loginDeviceService.isNewDevice(user.getId(), userAgent, deviceId);
            if (!newDevice || !Boolean.TRUE.equals(user.getLoginAlertsEnabled())) {
                return;
            }
            String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMM d, h:mm a"));
            String subject = "New login to Ebee";
            notificationPort.notifyUser(user, subject, "login-alert",
                    Map.of("firstName", user.getFirstName(), "loginTime", time, "email", user.getEmail(),
                            "device", LoginDeviceService.label(userAgent)),
                    Set.of());
        } catch (Exception e) {
            log.warn("Failed to send login alert to {}: {}", user.getEmail(), e.getMessage(), e);
        }
    }

    @Transactional
    @Override
    public UserResponse register(RegisterRequest request) {
        UserRequest userRequest = new UserRequest();
        userRequest.setEmail(request.getEmail());
        userRequest.setPassword(request.getPassword());
        userRequest.setFirstName(request.getFirstName());
        userRequest.setLastName(request.getLastName());
        userRequest.setPhoneNumber(PhoneUtils.normalize(request.getPhoneNumber()));
        userRequest.setRole(request.getRole());

        return userService.createUser(userRequest);
    }

    @Override
    public AuthResponse startSession(String email) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));
        Authentication authentication = authenticationOf(user);
        String refreshToken = jwtService.generateRefreshToken(authentication);
        UUID sessionId = sessionService.start(user.getId(), refreshToken, jwtService.getExpirationDate(refreshToken));
        return sessionResponse(user, jwtService.generateToken(authentication, sessionId), refreshToken);
    }

    private static Authentication authenticationOf(User user) {
        return new UsernamePasswordAuthenticationToken(user.getEmail(), null, List.of(
                new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
    }

    @Override
    public AuthResponse refreshToken(String refreshToken) {
        final String email;
        try {
            email = jwtService.extractEmailFromToken(refreshToken);
        } catch (ExpiredJwtException e) {
            throw new AccessDeniedException("Session expired. Log in again.");
        } catch (JwtException e) {
            throw new AccessDeniedException("Session expired. Log in again.");
        }

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));

        if (!Boolean.TRUE.equals(user.getIsActive()) || user.getStatus() != UserStatus.ACTIVE) {
            throw new DisabledException("User account is not active");
        }

        if (user.getRole() == RoleType.DRIVER && driverRepository.findByUserId(user.getId())
                .map(d -> d.getAvailability() == DriverAvailability.SUSPENDED)
                .orElse(false)) {
            throw new AccessDeniedException("Your account is suspended");
        }

        Authentication authentication = authenticationOf(user);

        String newRefreshToken = jwtService.generateRefreshToken(authentication);
        UUID sessionId = sessionService.renew(user.getId(), refreshToken, newRefreshToken,
                        jwtService.getExpirationDate(newRefreshToken))
                .orElseThrow(() -> new AccessDeniedException("Session expired. Log in again."));
        return sessionResponse(user, jwtService.generateToken(authentication, sessionId), newRefreshToken);
    }

    private AuthResponse sessionResponse(User user, String token, String refreshToken) {
        return AuthResponse.builder()
                .token(token)
                .refreshToken(refreshToken)
                .userId(user.getId())
                .email(user.getEmail())
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .role(user.getRole())
                .mustChangePassword(user.getMustChangePassword())
                .expiresAt(jwtService.getExpirationDate(token))
                .driverId(driverId(user))
                .licenseNumber(licenseNumber(user))
                .driverAvailability(driverAvailability(user))
                .build();
    }

    private UUID driverId(User user) {
        return user.getRole() == RoleType.DRIVER
                ? driverRepository.findByUserId(user.getId()).map(Driver::getId).orElse(null)
                : null;
    }

    private String licenseNumber(User user) {
        return user.getRole() == RoleType.DRIVER
                ? driverRepository.findByUserId(user.getId()).map(Driver::getLicenseNumber).orElse(null)
                : null;
    }

    private String driverAvailability(User user) {
        return user.getRole() == RoleType.DRIVER
                ? driverRepository.findByUserId(user.getId()).map(d -> d.getAvailability().name()).orElse(null)
                : null;
    }

    @Transactional
    @Override
    public void logout(String email, UUID sessionId) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));
        if (sessionId != null) {
            sessionService.end(user.getId(), sessionId);
        } else {
            sessionService.endAll(user.getId());
        }
        agentRepository.clearFcmTokenOfUser(user.getId());
        driverRepository.clearFcmTokenOfUser(user.getId());
        auditLogService.record(AuditAction.LOGOUT, "User", user.getId(),
                "User " + user.getEmail() + " logged out");
    }

    @Transactional
    @Override
    public void changePassword(String email, String currentPassword, String newPassword) {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));

        if (!passwordEncoder.matches(currentPassword, user.getPassword())) {
            throw new IllegalArgumentException("Current password is wrong");
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        user.setPasswordChangedAt(java.time.LocalDateTime.now());
        userRepository.save(user);
        sessionService.endAll(user.getId());

        auditLogService.record(AuditAction.PASSWORD_CHANGE, "User", user.getId(),
                "User " + user.getEmail() + " changed their password");
        eventPublisher.publishEvent(new PasswordChangedEvent(this, user));
    }

    @Transactional
    @Override
    public void forgotPassword(String email, String clientIp) {
        // Checked before the user lookup so the response is the same whether or not the email exists.
        if (!rateLimitingService.isPasswordResetAllowed(email, clientIp)) {
            log.warn("Forgot-password rate limit exceeded for ip={}", clientIp);
            throw new RateLimitException("Too many password reset requests. Please try again later.");
        }
        userRepository.findByEmail(email).ifPresent(user -> {
            otpService.generateAndSendOtp(user.getEmail());
            auditLogService.record(AuditAction.FORGOT_PASSWORD, "User", user.getId(),
                    "User " + user.getEmail() + " requested password reset");
        });
    }

    @Override
    public String verifyOtp(String email, String otp) {
        Optional<User> userOpt = userRepository.findByEmail(email);

        if (userOpt.isEmpty() || !otpService.verifyOtp(userOpt.get().getEmail(), otp)) {
            throw new IllegalArgumentException("Invalid or expired code");
        }

        return generateResetToken(userOpt.get());
    }

    @Transactional
    @Override
    public void resetPassword(String resetToken, String newPassword) {
        String email = extractEmailFromResetToken(resetToken);

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("User", "email", email));

        if (!jwtService.resetTokenMatches(resetToken, user.getPassword())) {
            throw new IllegalArgumentException("Invalid or expired reset link");
        }

        user.setPassword(passwordEncoder.encode(newPassword));
        user.setMustChangePassword(false);
        user.setPasswordChangedAt(LocalDateTime.now());
        userRepository.save(user);
        sessionService.endAll(user.getId());

        auditLogService.record(AuditAction.PASSWORD_RESET, "User", user.getId(),
                "Password reset completed for " + user.getEmail());
        eventPublisher.publishEvent(new PasswordChangedEvent(this, user));
    }

    private String generateResetToken(User user) {
        return jwtService.generateResetToken(user.getEmail(), user.getPassword());
    }

    private String extractEmailFromResetToken(String token) {
        return jwtService.extractEmailFromResetToken(token);
    }
}
