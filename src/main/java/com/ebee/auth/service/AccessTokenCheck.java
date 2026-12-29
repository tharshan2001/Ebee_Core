package com.ebee.auth.service;

import com.ebee.auth.security.UserPrincipal;
import com.ebee.common.port.AccessTokenPort;
import io.jsonwebtoken.JwtException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class AccessTokenCheck implements AccessTokenPort {

    private final JwtService jwtService;
    private final UserDetailsServiceImpl userDetailsService;

    public AccessTokenCheck(JwtService jwtService, UserDetailsServiceImpl userDetailsService) {
        this.jwtService = jwtService;
        this.userDetailsService = userDetailsService;
    }

    @Override
    public boolean isUsable(String token) {
        try {
            UserDetails user = userDetailsService.loadUserByUsername(jwtService.extractEmail(token));
            boolean suspended = user instanceof UserPrincipal principal && principal.isSuspendedDriver();
            return !suspended && jwtService.isTokenValid(token, user);
        } catch (JwtException | AuthenticationException e) {
            return false;
        }
    }

    @Override
    public boolean isSignedIn(UUID sessionId) {
        return jwtService.isSessionOpen(sessionId);
    }
}
