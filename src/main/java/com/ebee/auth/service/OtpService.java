package com.ebee.auth.service;

import com.ebee.notification.NotificationPort;
import com.ebee.notification.model.EmailRequest;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
@RequiredArgsConstructor
public class OtpService {

    private static final long OTP_TTL_SECONDS = 300;
    private static final int OTP_LENGTH = 6;
    private static final int MAX_OTP_ATTEMPTS = 5;
    private static final String OTP_KEY_PREFIX = "otp:";
    private static final String OTP_ATTEMPTS_KEY_PREFIX = "otp:attempts:";

    private final StringRedisTemplate redisTemplate;
    private final NotificationPort notificationPort;
    private final UserRepository userRepository;

    private static final String PASSWORD_RESET = "password reset";

    public void generateAndSendOtp(String email) {
        generateAndSendOtp(email, PASSWORD_RESET);
    }

    public void generateAndSendOtp(String email, String purpose) {
        String otp = generateOtp();
        redisTemplate.opsForValue().set(OTP_KEY_PREFIX + owner(email, purpose), sha256Hex(otp), OTP_TTL_SECONDS, TimeUnit.SECONDS);
        if (PASSWORD_RESET.equals(purpose)) {
            // A new code gets its own tries. How often one can be asked for is limited (RateLimitingService).
            redisTemplate.delete(OTP_ATTEMPTS_KEY_PREFIX + owner(email, purpose));
        }

        User user = userRepository.findByEmail(email).orElse(null);
        String subject = "Ebee code for " + purpose;
        var p = Map.of("otp", otp, "purpose", purpose);
        if (user != null) {
            notificationPort.notifyUser(user, subject, "otp", p, Set.of());
        } else {
            notificationPort.sendEmail(EmailRequest.builder()
                    .to(email)
                    .subject(subject)
                    .body("Your Ebee code for " + purpose + " is " + otp + "\n\n"
                            + "It works for 5 minutes. Never share it with anyone; Ebee will never ask for it.\n\n"
                            + "If you did not ask for this, ignore this email.")
                    .html(false)
                    .build());
        }

        log.info("OTP sent to {} for '{}' via email{}", email, purpose, user != null && user.getPhoneNumber() != null ? " and SMS" : "");
    }

    /** Checks a password reset code. */
    public boolean verifyOtp(String email, String otp) {
        return verifyOtp(email, otp, PASSWORD_RESET);
    }

    /** A code only passes for the purpose it was sent for. */
    public boolean verifyOtp(String email, String otp, String purpose) {
        String key = OTP_KEY_PREFIX + owner(email, purpose);
        String attemptsKey = OTP_ATTEMPTS_KEY_PREFIX + owner(email, purpose);

        if (Boolean.TRUE.equals(redisTemplate.hasKey(attemptsKey))) {
            String attemptsStr = redisTemplate.opsForValue().get(attemptsKey);
            int attempts = attemptsStr != null ? Integer.parseInt(attemptsStr) : 0;
            if (attempts >= MAX_OTP_ATTEMPTS) {
                log.warn("OTP brute-force attempt blocked for {} after {} failed attempts", email, attempts);
                redisTemplate.delete(key);
                return false;
            }
        }

        String storedOtp = redisTemplate.opsForValue().get(key);

        if (storedOtp == null) {
            return false;
        }

        if (!MessageDigest.isEqual(storedOtp.getBytes(StandardCharsets.UTF_8), sha256Hex(otp.trim()).getBytes(StandardCharsets.UTF_8))) {
            Long attempts = redisTemplate.opsForValue().increment(attemptsKey);
            if (attempts != null && attempts == 1) {
                redisTemplate.expire(attemptsKey, 5, TimeUnit.MINUTES);
            }
            if (attempts != null && attempts >= MAX_OTP_ATTEMPTS) {
                redisTemplate.expire(attemptsKey, OTP_TTL_SECONDS, TimeUnit.SECONDS);
                redisTemplate.delete(key);
                log.warn("OTP invalidated for {} after {} failed attempts", email, attempts);
            }
            return false;
        }

        redisTemplate.delete(key);
        redisTemplate.delete(attemptsKey);
        return true;
    }

    /** Password reset codes keep the plain name; every other purpose has its own. */
    private static String owner(String email, String purpose) {
        return PASSWORD_RESET.equals(purpose) ? email : purpose + ":" + email;
    }

    private static String sha256Hex(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new RuntimeException("SHA-256 not available", e);
        }
    }

    private String generateOtp() {
        SecureRandom random = new SecureRandom();
        StringBuilder otp = new StringBuilder(OTP_LENGTH);
        for (int i = 0; i < OTP_LENGTH; i++) {
            otp.append(random.nextInt(10));
        }
        return otp.toString();
    }
}
