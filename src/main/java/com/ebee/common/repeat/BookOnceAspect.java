package com.ebee.common.repeat;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;

/** Refuses repeats of requests marked {@link BookOnce}. Without Redis nothing is refused: saving comes first. */
@Aspect
@Component
public class BookOnceAspect {

    private static final Logger log = LoggerFactory.getLogger(BookOnceAspect.class);
    private static final String PREFIX = "book-once:";
    /** Longer than any request takes, so a crash in the middle does not block the entry for long. */
    private static final Duration WHILE_SAVING = Duration.ofSeconds(60);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public BookOnceAspect(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    @Around("@annotation(once)")
    public Object bookOnce(ProceedingJoinPoint call, BookOnce once) throws Throwable {
        String key = key(call);
        if (key == null) {
            return call.proceed();
        }
        if (!claim(key)) {
            throw new IllegalStateException(
                    "This was already sent a moment ago, so it was not saved twice. Check the list before you add it again.");
        }
        Object result;
        try {
            result = call.proceed();
        } catch (Throwable refused) {
            // Nothing was booked: the corrected or repeated try must go through.
            release(key);
            throw refused;
        }
        keep(key, once.seconds());
        return result;
    }

    private boolean claim(String key) {
        try {
            return !Boolean.FALSE.equals(redis.opsForValue().setIfAbsent(key, "1", WHILE_SAVING));
        } catch (RuntimeException e) {
            log.warn("Repeat check skipped, Redis is not reachable: {}", e.getMessage());
            return true;
        }
    }

    private void keep(String key, int seconds) {
        try {
            redis.expire(key, Duration.ofSeconds(seconds));
        } catch (RuntimeException e) {
            log.warn("Repeat check could not be shortened: {}", e.getMessage());
        }
    }

    private void release(String key) {
        try {
            redis.delete(key);
        } catch (RuntimeException e) {
            log.warn("Repeat check could not be cleared: {}", e.getMessage());
        }
    }

    /** Who sent it, where to and everything in it; null outside a web request. */
    private String key(ProceedingJoinPoint call) {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return null;
        }
        HttpServletRequest request = attributes.getRequest();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            add(digest, request.getMethod() + " " + request.getRequestURI());
            add(digest, request.getUserPrincipal() != null ? request.getUserPrincipal().getName() : "");
            for (Object argument : call.getArgs()) {
                if (argument instanceof MultipartFile file) {
                    digest.update(file.getBytes());
                } else {
                    add(digest, objectMapper.writeValueAsString(argument));
                }
            }
            return PREFIX + HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            log.warn("Repeat check skipped for {}: {}", request.getRequestURI(), e.getMessage());
            return null;
        }
    }

    private static void add(MessageDigest digest, String part) {
        digest.update(part.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
    }
}
