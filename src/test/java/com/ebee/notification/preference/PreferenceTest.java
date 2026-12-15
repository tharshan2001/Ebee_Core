package com.ebee.notification.preference;

import com.ebee.auth.config.JwtProperties;
import com.ebee.notification.config.NotificationProperties;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PreferenceTest {

    private final UUID id = UUID.randomUUID();
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PreferenceService service = new PreferenceService(jdbc);
    private final PreferenceLinks links = new PreferenceLinks(
            new JwtProperties("s".repeat(40), "r".repeat(40), null, null), new NotificationProperties());

    @SuppressWarnings("unchecked")
    private void noRowsSaved() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any(), any())).thenReturn(List.of());
    }

    @Test
    void missingRowsUseTheDefaults() {
        noRowsSaved();
        assertThat(service.allows(PreferenceOwner.CUSTOMER, id, PreferenceCategory.OFFERS, PreferenceService.Channel.EMAIL)).isTrue();
        assertThat(service.allows(PreferenceOwner.CUSTOMER, id, PreferenceCategory.OFFERS, PreferenceService.Channel.SMS)).isFalse();
    }

    @Test
    void securityAndOrderConfirmationMessagesAreNeverListed() {
        for (String always : List.of("otp", "password-changed", "order-created-customer",
                "order-cancelled-customer", "delivery-status-customer", "agent-status-changed")) {
            assertThat(PreferenceCategory.forTemplate(always)).as(always).isEmpty();
        }
        assertThat(service.allows(PreferenceOwner.CUSTOMER, id, "otp", PreferenceService.Channel.SMS)).isTrue();
    }

    @Test
    void aTemplateOfAnotherOwnerIsNotGated() {
        // An agent-only category must not silence the same template sent to a customer.
        assertThat(service.allows(PreferenceOwner.CUSTOMER, id, "order-created-agent", PreferenceService.Channel.EMAIL)).isTrue();
    }

    @Test
    void everyListedTemplateHasAFile() {
        for (PreferenceCategory c : PreferenceCategory.values()) {
            assertThat(c.label()).isNotBlank();
        }
        for (String t : List.of("order-status-customer", "delivery-assigned-customer", "order-created-agent", "order-status-agent",
                "order-cancelled-agent", "order-commission-calculated", "commission-status-changed", "reminder-early",
                "reminder-due", "low-stock-alert", "expiring-stock", "login-alert")) {
            assertThat(PreferenceCategory.forTemplate(t)).as(t).isPresent();
            assertThat(getClass().getResource("/templates/notification/" + t + "-email.html")).as(t).isNotNull();
        }
        assertThat(PreferenceCategory.forTemplate("reminder-due")).contains(PreferenceCategory.REMINDERS);
    }

    @Test
    void stoppingOffersTurnsBothChannelsOff() {
        service.stopOffers(PreferenceOwner.CUSTOMER, id);
        verify(jdbc).update(org.mockito.ArgumentMatchers.contains("email = false, sms = false"),
                org.mockito.ArgumentMatchers.eq("CUSTOMER"), org.mockito.ArgumentMatchers.eq(id), org.mockito.ArgumentMatchers.eq("OFFERS"));
        assertThatThrownBy(() -> service.stopOffers(PreferenceOwner.USER, id)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void youCannotChangeSomeoneElsesCategoryOrAnUnavailableChannel() {
        assertThatThrownBy(() -> service.set(PreferenceOwner.CUSTOMER, id, PreferenceCategory.REMINDERS,
                PreferenceService.Channel.EMAIL, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.set(PreferenceOwner.USER, id, PreferenceCategory.EXPIRING_STOCK,
                PreferenceService.Channel.SMS, true)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void linksRoundTripAndRefuseTampering() {
        String link = links.link(PreferenceOwner.AGENT, id);
        assertThat(link).startsWith("https://ebee.lk/api/preferences/");
        String token = link.substring(link.lastIndexOf('/') + 1);
        PreferenceLinks.Subject who = links.parse(token);
        assertThat(who.owner()).isEqualTo(PreferenceOwner.AGENT);
        assertThat(who.id()).isEqualTo(id);
        assertThatThrownBy(() -> links.parse(token + "x")).isInstanceOf(IllegalArgumentException.class);
        assertThat(links.stopOffersLink(PreferenceOwner.AGENT, id)).endsWith("/stop-offers");
    }
}
