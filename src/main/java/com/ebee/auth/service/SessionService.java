package com.ebee.auth.service;

import com.ebee.auth.entity.RefreshToken;
import com.ebee.auth.repository.RefreshTokenRepository;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/** The renewable sessions of each account, one per device that signed in. */
@Service
@RequiredArgsConstructor
public class SessionService {

    /**
     * How long a replaced token still works: two tabs may renew at the same moment, and a phone may lose the
     * answer that carried its new token.
     */
    static final Duration GRACE = Duration.ofSeconds(60);

    private final RefreshTokenRepository tokens;

    /** Starts a session for a device that has just signed in. Other devices keep theirs. */
    @Transactional
    public UUID start(UUID userId, String refreshToken, LocalDateTime expiresAt) {
        UUID sessionId = UUID.randomUUID();
        add(userId, sessionId, refreshToken, expiresAt);
        return sessionId;
    }

    /** Replaces a session's token and returns the session, or nothing when the old token no longer counts. */
    @Transactional
    public Optional<UUID> renew(UUID userId, String oldToken, String newToken, LocalDateTime expiresAt) {
        tokens.lockUser(userId);
        LocalDateTime now = LocalDateTime.now();
        return tokens.findByTokenHashAndUserIdAndExpiresAtAfter(hash(oldToken), userId, now).map(old -> {
            LocalDateTime lastUse = now.plus(GRACE);
            if (old.getExpiresAt().isAfter(lastUse)) {
                old.setExpiresAt(lastUse);
            }
            add(userId, old.getSessionId(), newToken, expiresAt);
            return old.getSessionId();
        });
    }

    /** Signs one device out. */
    @Transactional
    public void end(UUID userId, UUID sessionId) {
        tokens.lockUser(userId);
        tokens.deleteSession(userId, sessionId);
    }

    /** Signs every device out, as after a password change. */
    @Transactional
    public void endAll(UUID userId) {
        tokens.lockUser(userId);
        tokens.deleteAllOfUser(userId);
    }

    @Scheduled(cron = "0 30 3 * * *")
    @SchedulerLock(name = "deleteExpiredSessions", lockAtMostFor = "PT5M")
    @Transactional
    public void deleteExpired() {
        tokens.deleteExpired(LocalDateTime.now());
    }

    private void add(UUID userId, UUID sessionId, String token, LocalDateTime expiresAt) {
        tokens.save(RefreshToken.builder()
                .userId(userId).sessionId(sessionId).tokenHash(hash(token)).expiresAt(expiresAt).build());
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
