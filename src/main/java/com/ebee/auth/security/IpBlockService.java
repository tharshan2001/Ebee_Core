package com.ebee.auth.security;

import com.ebee.auth.config.IpBlockProperties;
import com.ebee.common.util.RequestUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;

/**
 * Blocks IPs that keep misbehaving on public endpoints. Strikes and blocks live in Redis so they hold across
 * restarts and instances. Each repeat offence blocks for longer (15 min, 1 h, 24 h by default). Loopback and
 * private addresses and the allowlist are never blocked. If Redis fails the request goes through: this is a
 * guard on top of the rate limits, not a reason to take the site down.
 */
@Service
public class IpBlockService {

    private static final Logger log = LoggerFactory.getLogger(IpBlockService.class);
    private static final Duration OFFENCE_MEMORY = Duration.ofDays(7);

    private final StringRedisTemplate redis;
    private final IpBlockProperties props;

    public IpBlockService(StringRedisTemplate redis, IpBlockProperties props) {
        this.redis = redis;
        this.props = props;
    }

    public boolean enabled() {
        return props.enabled();
    }

    /** Seconds left on a block, or 0 if the IP is not blocked. In log-only mode nothing is ever blocked. */
    public long blockedSeconds(String ip) {
        if (!props.enabled() || props.logOnly() || exempt(ip)) {
            return 0;
        }
        try {
            Long ttl = redis.getExpire("ipblock:" + ip);
            return ttl != null && ttl > 0 ? ttl : 0;
        } catch (RuntimeException e) {
            log.error("IP block check failed, letting the request through: {}", e.getMessage());
            return 0;
        }
    }

    /** One rate-limited (429) response on a public path. */
    public void rateLimited(String ip) {
        strike(ip, "limit", props.strikesToBlock(), Duration.ofMinutes(props.strikeWindowMinutes()));
    }

    /** A wrong login from this IP, whatever the email. */
    public void failedLogin(String ip) {
        strike(ip, "login", props.failedLoginsToBlock(), Duration.ofMinutes(15));
    }

    /** A webhook call with a missing or wrong signature. */
    public void badWebhookSignature(String ip) {
        strike(ip, "webhook", props.badWebhookSignaturesToBlock(), Duration.ofMinutes(10));
    }

    private void strike(String ip, String kind, int allowed, Duration window) {
        if (!props.enabled() || exempt(ip)) {
            return;
        }
        try {
            String key = "ipstrike:" + kind + ":" + ip;
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1) {
                redis.expire(key, window);
            }
            if (count != null && count >= allowed) {
                redis.delete(key);
                block(ip, kind);
            }
        } catch (RuntimeException e) {
            log.error("IP strike could not be recorded: {}", e.getMessage());
        }
    }

    private void block(String ip, String reason) {
        String offenceKey = "ipoffence:" + ip;
        Long offences = redis.opsForValue().increment(offenceKey);
        redis.expire(offenceKey, OFFENCE_MEMORY);
        List<Integer> steps = props.blockMinutes();
        int minutes = steps.get((int) Math.min(offences == null ? 0 : offences - 1, steps.size() - 1));
        if (props.logOnly()) {
            log.warn("IP {} WOULD be blocked for {} min ({}), log-only mode", ip, minutes, reason);
            return;
        }
        redis.opsForValue().set("ipblock:" + ip, reason, Duration.ofMinutes(minutes));
        log.warn("IP {} blocked for {} min ({}), offence {}", ip, minutes, reason, offences);
    }

    private boolean exempt(String ip) {
        return ip == null || RequestUtils.isTrustedProxy(ip) || props.allowlist().contains(ip);
    }
}
