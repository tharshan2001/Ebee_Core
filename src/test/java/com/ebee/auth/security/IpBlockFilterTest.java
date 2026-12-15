package com.ebee.auth.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IpBlockFilterTest {

    private final IpBlockService service = mock(IpBlockService.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<IpBlockService> provider = mock(ObjectProvider.class);
    private final IpBlockFilter filter;

    IpBlockFilterTest() {
        when(provider.getIfAvailable()).thenReturn(service);
        when(service.enabled()).thenReturn(true);
        filter = new IpBlockFilter(provider);
    }

    private MockHttpServletRequest request(String method, String path) {
        MockHttpServletRequest r = new MockHttpServletRequest(method, path);
        r.setServletPath(path);
        r.setRemoteAddr("203.0.113.9");
        return r;
    }

    @Test
    void blockedIpGetsTooManyRequestsAndNeverReachesTheApp() throws Exception {
        when(service.blockedSeconds("203.0.113.9")).thenReturn(600L);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request("GET", "/api/products"), response, chain);

        assertEquals(429, response.getStatus());
        assertEquals("600", response.getHeader("Retry-After"));
        assertEquals(null, chain.getRequest());
    }

    @Test
    void aTooManyRequestsAnswerOnAPublicPathIsAStrike() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest rq, jakarta.servlet.ServletResponse rs) throws java.io.IOException {
                ((MockHttpServletResponse) rs).setStatus(429);
            }
        };
        filter.doFilter(request("POST", "/api/shop/auth/code"), response, chain);
        verify(service).rateLimited("203.0.113.9");
    }

    @Test
    void aTooManyRequestsAnswerOnAStaffPathIsNotAStrike() throws Exception {
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest rq, jakarta.servlet.ServletResponse rs) {
                ((MockHttpServletResponse) rs).setStatus(429);
            }
        };
        filter.doFilter(request("POST", "/api/orders"), new MockHttpServletResponse(), chain);
        verify(service, never()).rateLimited("203.0.113.9");
    }

    @Test
    void wrongLoginIsCountedPerIp() throws Exception {
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest rq, jakarta.servlet.ServletResponse rs) {
                ((MockHttpServletResponse) rs).setStatus(401);
            }
        };
        filter.doFilter(request("POST", "/api/auth/login"), new MockHttpServletResponse(), chain);
        verify(service).failedLogin("203.0.113.9");
    }

    @Test
    void publicPathList() {
        assertTrue(IpBlockFilter.isPublic("GET", "/api/products/1"));
        assertTrue(IpBlockFilter.isPublic("POST", "/api/agent-applications"));
        assertFalse(IpBlockFilter.isPublic("GET", "/api/agent-applications"));
        assertFalse(IpBlockFilter.isPublic("POST", "/api/products"));
        assertFalse(IpBlockFilter.isPublic("GET", "/api/orders"));
    }
}
