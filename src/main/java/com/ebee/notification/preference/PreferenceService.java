package com.ebee.notification.preference;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads and saves what each person has chosen to receive. */
@Service
public class PreferenceService {

    public enum Channel { EMAIL, SMS }

    /** One row of the preferences page. */
    public record Setting(PreferenceCategory category, boolean email, boolean sms) { }

    private final JdbcTemplate jdbc;

    public PreferenceService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** True when this message may go out on this channel to this person. Unlisted messages always do. */
    public boolean allows(PreferenceOwner owner, UUID ownerId, String templateName, Channel channel) {
        Optional<PreferenceCategory> category = PreferenceCategory.forTemplate(templateName);
        return category.filter(c -> c.owner() == owner).map(c -> allows(owner, ownerId, c, channel)).orElse(true);
    }

    public boolean allows(PreferenceOwner owner, UUID ownerId, PreferenceCategory category, Channel channel) {
        Setting s = setting(owner, ownerId, category);
        return channel == Channel.EMAIL ? s.email() : s.sms() && category.smsAvailable();
    }

    public Setting setting(PreferenceOwner owner, UUID ownerId, PreferenceCategory category) {
        List<Setting> rows = jdbc.query(
                "SELECT email, sms FROM notification_preferences WHERE owner_type = ? AND owner_id = ? AND category = ?",
                (rs, i) -> new Setting(category, rs.getBoolean("email"), rs.getBoolean("sms")),
                owner.name(), ownerId, category.name());
        return rows.isEmpty() ? new Setting(category, category.defaultEmail(), category.defaultSms()) : rows.get(0);
    }

    public List<Setting> settings(PreferenceOwner owner, UUID ownerId) {
        return PreferenceCategory.forOwner(owner).stream().map(c -> setting(owner, ownerId, c)).toList();
    }

    /** Saves one switch, keeping the other channel as it is now. */
    public void set(PreferenceOwner owner, UUID ownerId, PreferenceCategory category, Channel channel, boolean on) {
        if (category.owner() != owner) {
            throw new IllegalArgumentException("That message type is not one you can change.");
        }
        if (channel == Channel.SMS && !category.smsAvailable()) {
            throw new IllegalArgumentException("We do not send this one by text.");
        }
        Setting now = setting(owner, ownerId, category);
        boolean email = channel == Channel.EMAIL ? on : now.email();
        boolean sms = channel == Channel.SMS ? on : now.sms();
        jdbc.update("INSERT INTO notification_preferences (owner_type, owner_id, category, email, sms) VALUES (?, ?, ?, ?, ?) "
                        + "ON CONFLICT (owner_type, owner_id, category) DO UPDATE SET email = EXCLUDED.email, sms = EXCLUDED.sms, updated_at = now()",
                owner.name(), ownerId, category.name(), email, sms);
    }

    /** Both channels off for offers and news. */
    public void stopOffers(PreferenceOwner owner, UUID ownerId) {
        PreferenceCategory offers = PreferenceCategory.offersFor(owner)
                .orElseThrow(() -> new IllegalArgumentException("There are no offers to stop."));
        jdbc.update("INSERT INTO notification_preferences (owner_type, owner_id, category, email, sms) VALUES (?, ?, ?, false, false) "
                        + "ON CONFLICT (owner_type, owner_id, category) DO UPDATE SET email = false, sms = false, updated_at = now()",
                owner.name(), ownerId, offers.name());
    }

    /** The address shown at the top of the page, so people know whose choices these are. */
    public String contact(PreferenceOwner owner, UUID ownerId) {
        String sql = switch (owner) {
            case CUSTOMER -> "SELECT email FROM customers WHERE id = ?";
            case AGENT -> "SELECT u.email FROM agents a JOIN users u ON u.id = a.user_id WHERE a.id = ?";
            case USER -> "SELECT email FROM users WHERE id = ?";
        };
        List<String> found = jdbc.queryForList(sql, String.class, ownerId);
        return found.isEmpty() || found.get(0) == null ? "" : found.get(0);
    }
}
