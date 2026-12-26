package com.ebee.auth.security;

import com.ebee.auth.config.RateLimitingProperties;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class RateLimitingService {

    private final RateLimitingProperties rateLimitingProperties;

    private final Map<String, SlidingWindow> loginAttempts = new ConcurrentHashMap<>();
    private final Map<String, SlidingWindow> genericRateLimiters = new ConcurrentHashMap<>();
    private final Map<String, SlidingWindow> ipRateLimiters = new ConcurrentHashMap<>();
    private final Map<String, SlidingWindow> passwordResetLimiters = new ConcurrentHashMap<>();

    private final Map<String, SlidingWindow> readLimiters = new ConcurrentHashMap<>();
    private final Map<String, SlidingWindow> applicationLimiters = new ConcurrentHashMap<>();

    private static final int APPLICATIONS_PER_HOUR = 3;

    private final ScheduledExecutorService cleaner = Executors.newSingleThreadScheduledExecutor();

    public RateLimitingService(RateLimitingProperties rateLimitingProperties) {
        this.rateLimitingProperties = rateLimitingProperties;
    }

    @PostConstruct
    void startCleaner() {
        cleaner.scheduleAtFixedRate(this::cleanup, 1, 1, TimeUnit.MINUTES);
    }

    @PreDestroy
    public void shutdown() {
        cleaner.shutdown();
    }

    public boolean isLoginAllowed(String key) {
        SlidingWindow window = loginAttempts.computeIfAbsent(key,
                k -> new SlidingWindow(rateLimitingProperties.getLogin().getMaxAttempts(),
                        rateLimitingProperties.getLogin().getWindowMinutes()));
        return window.tryAcquire();
    }

    /** Counts one try at an account from anywhere. True once guesses spread over many addresses pass a far higher cap. */
    public boolean isLoginFlooded(String account) {
        return !loginAttempts.computeIfAbsent("account:" + account,
                k -> new SlidingWindow(rateLimitingProperties.getLogin().getMaxAttempts() * 10,
                        rateLimitingProperties.getLogin().getWindowMinutes())).tryAcquire();
    }

    public boolean isAllowed(String key) {
        SlidingWindow window = genericRateLimiters.computeIfAbsent(key,
                k -> new SlidingWindow(rateLimitingProperties.getGeneric().getMaxRequests(),
                        rateLimitingProperties.getGeneric().getWindowMinutes()));
        return window.tryAcquire();
    }

    public boolean isIpAllowed(String ip) {
        SlidingWindow window = ipRateLimiters.computeIfAbsent(ip,
                k -> new SlidingWindow(rateLimitingProperties.getIp().getMaxRequests(),
                        rateLimitingProperties.getIp().getWindowMinutes()));
        return window.tryAcquire();
    }

    /** A generous cap on reads from one IP; it stops scraping and floods, not normal browsing. */
    public boolean isReadAllowed(String ip) {
        SlidingWindow window = readLimiters.computeIfAbsent(ip,
                k -> new SlidingWindow(rateLimitingProperties.getRead().getMaxRequests(),
                        rateLimitingProperties.getRead().getWindowMinutes()));
        return window.tryAcquire();
    }

    /** The public agent application form emails the applicant and alerts every admin. */
    public boolean isApplicationAllowed(String ip) {
        return applicationLimiters.computeIfAbsent(ip, k -> new SlidingWindow(APPLICATIONS_PER_HOUR, 60)).tryAcquire();
    }

    /**
     * Per-email and per-IP limit for forgot-password. Both windows are consumed on
     * every call, so an attacker can't use one address to spam many inboxes or
     * many addresses to hammer one inbox.
     */
    public boolean isPasswordResetAllowed(String email, String clientIp) {
        var cfg = rateLimitingProperties.getPasswordReset();
        String emailKey = "email:" + (email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT));
        boolean emailOk = passwordResetLimiters
                .computeIfAbsent(emailKey, k -> new SlidingWindow(cfg.getMaxPerEmail(), cfg.getWindowMinutes()))
                .tryAcquire();
        boolean ipOk = passwordResetLimiters
                .computeIfAbsent("ip:" + clientIp, k -> new SlidingWindow(cfg.getMaxPerIp(), cfg.getWindowMinutes()))
                .tryAcquire();
        return emailOk && ipOk;
    }

    public void resetLoginAttempts(String key) {
        loginAttempts.remove(key);
    }

    private void cleanup() {
        long now = System.currentTimeMillis();
        loginAttempts.values().removeIf(w -> now - w.getWindowStart() > w.getWindowDurationMs());
        genericRateLimiters.values().removeIf(w -> now - w.getWindowStart() > w.getWindowDurationMs());
        ipRateLimiters.values().removeIf(w -> now - w.getWindowStart() > w.getWindowDurationMs());
        passwordResetLimiters.values().removeIf(w -> now - w.getWindowStart() > w.getWindowDurationMs());
        readLimiters.values().removeIf(w -> now - w.getWindowStart() > w.getWindowDurationMs());
        applicationLimiters.values().removeIf(w -> now - w.getWindowStart() > w.getWindowDurationMs());
    }

    private static class SlidingWindow {
        private final int maxRequests;
        private final long windowDurationMs;
        private final java.util.Deque<Long> timestamps = new java.util.concurrent.ConcurrentLinkedDeque<>();

        SlidingWindow(int maxRequests, long windowMinutes) {
            this.maxRequests = maxRequests;
            this.windowDurationMs = windowMinutes * 60 * 1000;
        }

        synchronized boolean tryAcquire() {
            long now = System.currentTimeMillis();
            long cutoff = now - windowDurationMs;
            while (!timestamps.isEmpty() && timestamps.peekFirst() < cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequests) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }

        long getWindowStart() {
            Long first = timestamps.peekFirst();
            return first != null ? first : System.currentTimeMillis();
        }

        long getWindowDurationMs() {
            return windowDurationMs;
        }
    }
}
