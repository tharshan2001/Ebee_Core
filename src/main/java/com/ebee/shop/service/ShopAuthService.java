package com.ebee.shop.service;

import com.ebee.common.exception.RateLimitException;
import com.ebee.notification.model.SmsRequest;
import com.ebee.notification.sender.SmsSender;
import com.ebee.shop.entity.CustomerSession;
import com.ebee.shop.repository.CustomerSessionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;

/** Customer sign-in: a code by SMS, then a long-lived session for that phone. */
@Service
public class ShopAuthService {

    public static final Duration SESSION_LIFE = Duration.ofDays(30);

    private static final Logger log = LoggerFactory.getLogger(ShopAuthService.class);
    private static final Duration CODE_LIFE = Duration.ofMinutes(5);
    private static final Duration RESEND_AFTER = Duration.ofSeconds(45);
    private static final Duration WINDOW = Duration.ofHours(1);
    private static final int CODES_PER_PHONE = 5;
    private static final int CODES_PER_IP = 20;
    /** Every code costs an SMS: this caps what a flood of made-up numbers can spend. */
    private static final int CODES_IN_ALL = 200;
    private static final int GUESSES_PER_CODE = 5;

    private final StringRedisTemplate redis;
    private final SmsSender smsSender;
    private final CustomerSessionRepository sessions;
    private final SecureRandom random = new SecureRandom();

    public ShopAuthService(StringRedisTemplate redis, SmsSender smsSender,
                           CustomerSessionRepository sessions) {
        this.redis = redis;
        this.smsSender = smsSender;
        this.sessions = sessions;
    }

    /** The answer is the same whether or not the number is a customer's. */
    public void sendCode(String phone, String clientIp) {
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("shop:wait:" + phone, "1", RESEND_AFTER))) {
            throw new RateLimitException("Wait a moment before asking for another code");
        }
        limit("shop:sent:phone:" + phone, CODES_PER_PHONE);
        limit("shop:sent:ip:" + clientIp, CODES_PER_IP);
        limit("shop:sent:all", CODES_IN_ALL);

        String code = String.format("%06d", random.nextInt(1_000_000));
        redis.opsForValue().set("shop:code:" + phone, sha256(code), CODE_LIFE);
        redis.delete("shop:guesses:" + phone);

        var result = smsSender.send(SmsRequest.builder()
                .phoneNumbers(List.of(phone))
                .message(code + " is your eBee.lk code. It works for 5 minutes. Do not share it.")
                .build());
        if (!result.isSuccess()) {
            log.warn("Sign-in code SMS was not accepted: {}", result.getMessage());
            redis.delete("shop:wait:" + phone);
            throw new IllegalStateException("We could not send the code. Try again shortly.");
        }
    }

    private void limit(String key, int allowed) {
        Long sent = redis.opsForValue().increment(key);
        if (sent != null && sent == 1) {
            redis.expire(key, WINDOW);
        }
        if (sent != null && sent > allowed) {
            throw new RateLimitException("Too many codes requested. Try again in an hour.");
        }
    }

    /** Returns the session token; the caller puts it in an HttpOnly cookie. */
    @Transactional
    public String verify(String phone, String code) {
        String expected = redis.opsForValue().get("shop:code:" + phone);
        if (expected == null) {
            throw new IllegalArgumentException("That code has expired. Ask for a new one.");
        }
        Long guesses = redis.opsForValue().increment("shop:guesses:" + phone);
        redis.expire("shop:guesses:" + phone, CODE_LIFE);
        if (guesses != null && guesses > GUESSES_PER_CODE) {
            redis.delete("shop:code:" + phone);
            throw new RateLimitException("Too many wrong codes. Ask for a new one.");
        }
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                sha256(code).getBytes(StandardCharsets.UTF_8))) {
            throw new IllegalArgumentException("That code is not right");
        }
        redis.delete(List.of("shop:code:" + phone, "shop:guesses:" + phone));

        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.deleteExpired(LocalDateTime.now());
        sessions.save(new CustomerSession(phone, sha256(token), LocalDateTime.now().plus(SESSION_LIFE)));
        return token;
    }

    /** The session behind a cookie, or 401. */
    @Transactional(readOnly = true)
    public CustomerSession require(String token) {
        return (token == null || token.isBlank() ? java.util.Optional.<CustomerSession>empty()
                : sessions.findByTokenHash(sha256(token)))
                .filter(session -> session.getExpiresAt().isAfter(LocalDateTime.now()))
                .orElseThrow(() -> new BadCredentialsException("Sign in to continue"));
    }

    /** A phone belongs to whoever signed in on it last. */
    @Transactional
    public void registerPushToken(String sessionToken, String fcmToken) {
        require(sessionToken);
        sessions.clearPushToken(fcmToken);
        sessions.findByTokenHash(sha256(sessionToken)).ifPresent(session -> session.setFcmToken(fcmToken));
    }

    @Transactional
    public void signOut(String token) {
        if (token != null && !token.isBlank()) {
            sessions.deleteByTokenHash(sha256(token));
        }
    }

    /**
     * A one-time pass for the live socket, which the session cookie does not reach. The page asks for one
     * before each connection.
     */
    public String liveTicket(String sessionToken) {
        String phone = require(sessionToken).getPhone();
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String ticket = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        redis.opsForValue().set("shop:live:" + sha256(ticket), phone, Duration.ofMinutes(1));
        return ticket;
    }

    /** The phone behind a ticket, which is spent by asking; null if it is unknown or too old. */
    public String redeemLiveTicket(String ticket) {
        return redis.opsForValue().getAndDelete("shop:live:" + sha256(ticket));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
