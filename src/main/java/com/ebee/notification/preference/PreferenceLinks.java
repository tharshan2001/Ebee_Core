package com.ebee.notification.preference;

import com.ebee.auth.config.JwtProperties;
import com.ebee.notification.config.NotificationProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Date;
import java.util.UUID;

/** Signed links that open one person's preferences page without signing in. Valid for 30 days. */
@Service
public class PreferenceLinks {

    /** Whose page a link opens. */
    public record Subject(PreferenceOwner owner, UUID id) { }

    private static final long VALID_MILLIS = 30L * 24 * 60 * 60 * 1000;
    private static final String PURPOSE = "preferences";

    private final JwtProperties jwtProperties;
    private final NotificationProperties.Mail mail;

    public PreferenceLinks(JwtProperties jwtProperties, NotificationProperties properties) {
        this.jwtProperties = jwtProperties;
        this.mail = properties.getMail();
    }

    public String link(PreferenceOwner owner, UUID id) {
        return mail.getApiBaseUrl() + "/preferences/" + token(owner, id);
    }

    public String stopOffersLink(PreferenceOwner owner, UUID id) {
        return link(owner, id) + "/stop-offers";
    }

    public String token(PreferenceOwner owner, UUID id) {
        return Jwts.builder()
                .setSubject(id.toString())
                .claim("purpose", PURPOSE)
                .claim("owner", owner.name())
                .setIssuedAt(new Date())
                .setExpiration(new Date(System.currentTimeMillis() + VALID_MILLIS))
                .signWith(key(), io.jsonwebtoken.SignatureAlgorithm.HS256)
                .compact();
    }

    public Subject parse(String token) {
        try {
            Claims claims = Jwts.parser().verifyWith((javax.crypto.SecretKey) key()).build()
                    .parseSignedClaims(token).getPayload();
            if (!PURPOSE.equals(claims.get("purpose", String.class))) {
                throw new IllegalArgumentException();
            }
            return new Subject(PreferenceOwner.valueOf(claims.get("owner", String.class)), UUID.fromString(claims.getSubject()));
        } catch (Exception e) {
            throw new IllegalArgumentException("This link has expired or is not valid.");
        }
    }

    private Key key() {
        return Keys.hmacShaKeyFor(jwtProperties.getResetSecret().getBytes(StandardCharsets.UTF_8));
    }
}
