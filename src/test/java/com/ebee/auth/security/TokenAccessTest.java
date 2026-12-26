package com.ebee.auth.security;

import com.ebee.auth.config.JwtProperties;
import com.ebee.auth.service.JwtService;
import com.ebee.auth.service.UserDetailsServiceImpl;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import com.ebee.user.enums.UserStatus;
import com.ebee.user.repository.UserRepository;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/** Which bearer tokens sign a request in. */
@ExtendWith(MockitoExtension.class)
class TokenAccessTest {

    @Mock private UserRepository userRepository;
    @Mock private DriverRepository driverRepository;
    @InjectMocks private UserDetailsServiceImpl userDetailsService;

    private final JwtService jwtService = new JwtService(new JwtProperties(
            "test-secret-that-is-long-enough-for-hs256-signing", "unused", 60_000L, 600_000L),
            mock(com.ebee.auth.repository.RefreshTokenRepository.class));

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private Authentication signedInDriver(DriverAvailability availability) {
        User user = User.builder().id(UUID.randomUUID()).email("driver@ebee.lk").password("x")
                .role(RoleType.DRIVER).status(UserStatus.ACTIVE).isActive(true).build();
        lenient().when(userRepository.findByEmail("driver@ebee.lk")).thenReturn(Optional.of(user));
        lenient().when(driverRepository.findByUserId(user.getId()))
                .thenReturn(Optional.of(Driver.builder().user(user).availability(availability).build()));
        return new UsernamePasswordAuthenticationToken(
                "driver@ebee.lk", null, List.of(new SimpleGrantedAuthority("ROLE_DRIVER")));
    }

    private Authentication authenticationFor(String token) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/driver/dashboard");
        request.addHeader("Authorization", "Bearer " + token);
        new JwtAuthenticationFilter(jwtService, userDetailsService)
                .doFilter(request, new MockHttpServletResponse(), mock(FilterChain.class));
        return SecurityContextHolder.getContext().getAuthentication();
    }

    @Test
    void anAccessTokenSignsIn() throws Exception {
        Authentication driver = signedInDriver(DriverAvailability.AVAILABLE);

        assertThat(authenticationFor(jwtService.generateToken(driver))).isNotNull();
    }

    @Test
    void aRefreshTokenDoesNot() throws Exception {
        Authentication driver = signedInDriver(DriverAvailability.AVAILABLE);

        assertThat(authenticationFor(jwtService.generateRefreshToken(driver))).isNull();
    }

    @Test
    void aSuspendedDriversTokenDoesNot() throws Exception {
        Authentication driver = signedInDriver(DriverAvailability.SUSPENDED);

        assertThat(authenticationFor(jwtService.generateToken(driver))).isNull();
    }
}
