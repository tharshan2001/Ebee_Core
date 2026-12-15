package com.ebee.reminder.service;

import com.ebee.auth.config.JwtProperties;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.notification.config.NotificationProperties;
import com.ebee.reminder.entity.Reminder;
import com.ebee.reminder.enums.ReminderStatus;
import com.ebee.reminder.repository.ReminderRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.UUID;

/**
 * One-tap links in reminder messages: snooze for a while, or mark done, without signing in.
 * A link is signed, names one reminder and one action, and expires after two days.
 */
@Service
public class ReminderActionLinks {

    public enum Action { SNOOZE, DONE }

    /** What the person is told on the page after tapping. */
    public record Outcome(Action action, String title, int minutes) { }

    static final int SNOOZE_MINUTES = 15;
    private static final long VALID_MILLIS = 2L * 24 * 60 * 60 * 1000;
    private static final String PURPOSE = "reminder-action";

    private final JwtProperties jwtProperties;
    private final NotificationProperties.Mail mail;
    private final ReminderRepository reminderRepository;

    public ReminderActionLinks(JwtProperties jwtProperties, NotificationProperties properties,
                               ReminderRepository reminderRepository) {
        this.jwtProperties = jwtProperties;
        this.mail = properties.getMail();
        this.reminderRepository = reminderRepository;
    }

    public String link(Reminder reminder, Action action) {
        String token = Jwts.builder()
                .setSubject(reminder.getId().toString())
                .claim("purpose", PURPOSE)
                .claim("action", action.name())
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + VALID_MILLIS))
                .signWith(key(), SignatureAlgorithm.HS256)
                .compact();
        return mail.getApiBaseUrl() + "/reminder-actions/" + token;
    }

    @Transactional
    public Outcome perform(String token) {
        Claims claims;
        try {
            claims = Jwts.parser().verifyWith((javax.crypto.SecretKey) key()).build().parseSignedClaims(token).getPayload();
        } catch (Exception e) {
            throw new IllegalArgumentException("This link has expired or is not valid.");
        }
        if (!PURPOSE.equals(claims.get("purpose", String.class))) {
            throw new IllegalArgumentException("This link has expired or is not valid.");
        }
        Action action = Action.valueOf(claims.get("action", String.class));
        UUID id = UUID.fromString(claims.getSubject());
        Reminder reminder = reminderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Reminder", "id", id));
        if (reminder.getStatus() == ReminderStatus.CANCELLED) {
            throw new IllegalStateException("This reminder was cancelled.");
        }
        if (action == Action.DONE) {
            reminder.setStatus(ReminderStatus.COMPLETED);
            reminder.setCompletedAt(LocalDateTime.now());
        } else if (reminder.getStatus() == ReminderStatus.PENDING) {
            LocalDateTime next = LocalDateTime.now().plusMinutes(SNOOZE_MINUTES);
            reminder.setReminderDate(next.toLocalDate());
            reminder.setReminderTime(next.toLocalTime().withSecond(0).withNano(0));
            reminder.setAlertSent(false);
            reminder.setEarlyAlertSent(true);
        }
        reminderRepository.save(reminder);
        return new Outcome(action, reminder.getTitle(), SNOOZE_MINUTES);
    }

    private Key key() {
        return Keys.hmacShaKeyFor(jwtProperties.getResetSecret().getBytes(StandardCharsets.UTF_8));
    }
}
