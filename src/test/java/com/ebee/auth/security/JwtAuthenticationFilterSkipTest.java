package com.ebee.auth.security;

import com.ebee.auth.service.JwtService;
import com.ebee.auth.service.UserDetailsServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class JwtAuthenticationFilterSkipTest {

    private final JwtAuthenticationFilter filter =
            new JwtAuthenticationFilter(mock(JwtService.class), mock(UserDetailsServiceImpl.class));

    private boolean skips(String method, String path) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        return filter.shouldNotFilter(request);
    }

    @Test
    void publicApplicationFormIsNotParsedForTokens() {
        assertTrue(skips("POST", "/api/agent-applications"));
    }

    @Test
    void adminListAndDeleteOfApplicationsParseTheToken() {
        assertFalse(skips("GET", "/api/agent-applications"));
        assertFalse(skips("GET", "/api/agent-applications/3f2a1c9e-0000-0000-0000-000000000000"));
        assertFalse(skips("DELETE", "/api/agent-applications/3f2a1c9e-0000-0000-0000-000000000000"));
    }

    /** Combos are public too, but an admin's token has to be read or they would get the public view. */
    @Test
    void comboReadsParseTheToken() {
        assertFalse(skips("GET", "/api/combos"));
        assertFalse(skips("GET", "/api/combos/3f2a1c9e-0000-0000-0000-000000000000"));
    }
}
