package com.ebee.auth.security;

import com.ebee.common.util.RequestUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * First filter in the chain. Turns away blocked IPs, then watches the answer: a 429 on a public path is a
 * strike, a 401 on login or on the WhatsApp webhook counts toward its own limit. Enough strikes block the IP.
 */
@Component
public class IpBlockFilter extends OncePerRequestFilter {

    private final ObjectProvider<IpBlockService> blocks;

    public IpBlockFilter(ObjectProvider<IpBlockService> blocks) {
        this.blocks = blocks;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        IpBlockService service = blocks.getIfAvailable();
        if (service == null || !service.enabled() || isHealthCheck(request)) {
            chain.doFilter(request, response);
            return;
        }
        String ip = RequestUtils.getClientIp(request);

        long wait = service.blockedSeconds(ip);
        if (wait > 0) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setHeader("Retry-After", String.valueOf(wait));
            response.setContentType("application/json");
            response.getWriter().write("{\"success\":false,\"message\":\"Too many requests. Please try again later.\"}");
            return;
        }

        chain.doFilter(request, response);

        int status = response.getStatus();
        String path = request.getServletPath();
        if (status == HttpStatus.TOO_MANY_REQUESTS.value() && isPublic(request.getMethod(), path)) {
            service.rateLimited(ip);
        } else if (status == HttpStatus.UNAUTHORIZED.value()) {
            if (path.equals("/api/auth/login")) {
                service.failedLogin(ip);
            } else if (path.startsWith("/api/whatsapp/webhook")) {
                service.badWebhookSignature(ip);
            }
        }
    }

    private static boolean isHealthCheck(HttpServletRequest request) {
        return request.getServletPath().startsWith("/actuator/health");
    }

    /** The paths SecurityConfig lets through without a token. */
    static boolean isPublic(String method, String path) {
        return path.startsWith("/api/auth/login") || path.startsWith("/api/auth/refresh")
                || path.startsWith("/api/auth/forgot-password") || path.startsWith("/api/auth/verify-otp")
                || path.startsWith("/api/auth/reset-password")
                || path.startsWith("/api/shop/") || path.startsWith("/api/whatsapp/webhook")
                || path.startsWith("/ws") || path.startsWith("/raw-ws")
                || ("POST".equals(method) && path.equals("/api/agent-applications"))
                || ("GET".equals(method) && (path.startsWith("/api/products") || path.startsWith("/api/categories")
                        || path.startsWith("/api/combos")));
    }
}
