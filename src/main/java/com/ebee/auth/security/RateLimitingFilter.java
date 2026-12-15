package com.ebee.auth.security;

import com.ebee.common.util.RequestUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
public class RateLimitingFilter extends OncePerRequestFilter {

    private final RateLimitingService rateLimitingService;

    private static final Set<String> RATE_LIMIT_EXCLUSIONS = Set.of(
            "/api/driver/location",
            "/api/driver/device-token",
            "/api/agents/me/device-token"
    );

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String method = request.getMethod();

        String uri = request.getRequestURI();

        if ("GET".equalsIgnoreCase(method)) {
            if (!uri.startsWith("/actuator/health") && !rateLimitingService.isReadAllowed(RequestUtils.getClientIp(request))) {
                tooMany(response, "IP read rate limit exceeded: {}", RequestUtils.getClientIp(request));
                return;
            }
            filterChain.doFilter(request, response);
            return;
        }

        if (!"POST".equalsIgnoreCase(method)) {
            filterChain.doFilter(request, response);
            return;
        }

        if ("/api/agent-applications".equals(uri)
                && !rateLimitingService.isApplicationAllowed(RequestUtils.getClientIp(request))) {
            tooMany(response, "Agent application rate limit exceeded: {}", RequestUtils.getClientIp(request));
            return;
        }
        if (RATE_LIMIT_EXCLUSIONS.contains(uri)) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientIp = RequestUtils.getClientIp(request);

        if (!rateLimitingService.isIpAllowed(clientIp)) {
            tooMany(response, "IP rate limit exceeded: {}", clientIp);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private void tooMany(HttpServletResponse response, String logMessage, String ip) throws IOException {
        log.warn(logMessage, ip);
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType("application/json");
        response.getWriter().write("{\"success\":false,\"message\":\"Too many requests. Please try again later.\"}");
    }
}
