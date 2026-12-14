package com.ebee.auth.service;

import com.ebee.auth.security.UserPrincipal;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.user.enums.RoleType;
import com.ebee.user.entity.User;
import com.ebee.user.enums.UserStatus;
import com.ebee.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UserDetailsServiceImpl implements UserDetailsService {

    private final UserRepository userRepository;
    private final DriverRepository driverRepository;

    @Override
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("User not found with email: " + email));

        if (!user.getIsActive() || user.getStatus() != UserStatus.ACTIVE) {
            throw new DisabledException("User account is inactive or locked");
        }

        // Sign-in reports the suspension itself (AuthServiceImpl), so this is a flag and not an exception.
        boolean suspendedDriver = user.getRole() == RoleType.DRIVER
                && driverRepository.findByUserId(user.getId())
                        .map(d -> d.getAvailability() == DriverAvailability.SUSPENDED)
                        .orElse(false);

        return new UserPrincipal(user, suspendedDriver);
    }
}
