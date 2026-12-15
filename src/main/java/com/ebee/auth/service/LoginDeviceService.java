package com.ebee.auth.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

/** Tells a first sign-in from a new device apart from an everyday one. */
@Service
public class LoginDeviceService {

    private final JdbcTemplate jdbc;

    public LoginDeviceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Remembers the device and says whether to warn the person. A person's very first device is
     * recorded quietly, so nobody is alerted about their own first sign-in or on the day this
     * goes live.
     */
    public boolean isNewDevice(UUID userId, String userAgent, String deviceId) {
        boolean noAgent = userAgent == null || userAgent.isBlank();
        boolean noId = deviceId == null || deviceId.isBlank();
        if (noAgent && noId) {
            return false;
        }
        // Phones running the Ebee apps all send the same User-Agent, so an id the app keeps per install
        // (X-Device-Id) is part of the fingerprint when it is sent.
        String fingerprint = fingerprint((noAgent ? "" : userAgent) + "|" + (noId ? "" : deviceId.trim()));
        Integer known = jdbc.queryForObject("SELECT count(*) FROM login_devices WHERE user_id = ?", Integer.class, userId);
        int inserted = jdbc.update("INSERT INTO login_devices (user_id, fingerprint, label) VALUES (?, ?, ?) "
                + "ON CONFLICT (user_id, fingerprint) DO NOTHING", userId, fingerprint, label(userAgent));
        return inserted > 0 && known != null && known > 0;
    }

    static String fingerprint(String userAgent) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(userAgent.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /** A short, readable name such as "Chrome on Windows". */
    public static String label(String userAgent) {
        String ua = userAgent == null ? "" : userAgent;
        String browser = ua.contains("Edg/") ? "Edge"
                : ua.contains("OPR/") ? "Opera"
                : ua.contains("Firefox/") ? "Firefox"
                : ua.contains("Chrome/") ? "Chrome"
                : ua.contains("Safari/") ? "Safari"
                : ua.contains("okhttp") || ua.contains("Dalvik") ? "The Ebee app"
                : "A browser";
        String system = ua.contains("Android") ? "Android"
                : ua.contains("iPhone") || ua.contains("iPad") ? "iPhone"
                : ua.contains("Windows") ? "Windows"
                : ua.contains("Mac OS X") ? "Mac"
                : ua.contains("Linux") ? "Linux"
                : "";
        return system.isEmpty() ? browser : browser + " on " + system;
    }
}
