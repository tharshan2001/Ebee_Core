package com.ebee.seed;

import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.enums.UserStatus;
import com.ebee.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class SuperAdminSeeder implements CommandLineRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SuperAdminProperties properties;

    @Override
    public void run(String... args) {
        if (properties.getPassword() == null || properties.getPassword().isBlank()) {
            log.warn("SUPER_ADMIN_PASSWORD not set — skipping super admin creation");
            return;
        }

        User existing = userRepository.findByEmail(properties.getEmail()).orElse(null);
        if (existing != null) {
            // Not repaired automatically: it may have been deactivated on purpose.
            if (existing.getRole() != RoleType.SUPER_ADMIN || !Boolean.TRUE.equals(existing.getIsActive())) {
                log.warn("The account for SUPER_ADMIN_EMAIL is not an active super admin (role {}, active {})",
                        existing.getRole(), existing.getIsActive());
            }
            boolean updated = false;
            if (properties.getPhoneNumber() != null && !properties.getPhoneNumber().equals(existing.getPhoneNumber())) {
                existing.setPhoneNumber(properties.getPhoneNumber());
                updated = true;
            }
            if (updated) {
                userRepository.save(existing);
                log.info("Super admin updated: {} phone={}", existing.getEmail(), existing.getPhoneNumber());
            } else {
                log.info("Super admin already exists: {}", properties.getEmail());
            }
            return;
        }

        User superAdmin = User.builder()
                .email(properties.getEmail())
                .phoneNumber(properties.getPhoneNumber())
                .password(passwordEncoder.encode(properties.getPassword()))
                .firstName(properties.getFirstName())
                .lastName(properties.getLastName())
                .role(RoleType.SUPER_ADMIN)
                .status(UserStatus.ACTIVE)
                .isActive(true)
                .mustChangePassword(false)
                .loginAlertsEnabled(true)
                .passwordChangedAt(LocalDateTime.now())
                .build();

        userRepository.save(superAdmin);
        log.info("Super admin created: {}", properties.getEmail());
    }
}
