package com.ebee.auth.security;

import com.ebee.driver.config.TopicAuthorizationRegistry;
import com.ebee.reminder.service.ReminderActionLinks;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The whole database, every delivery, and reminder links that a mail scanner opens. */
@Transactional
@AutoConfigureMockMvc
class OfficeOnlyAccessTest extends RealDatabaseTest {

    @Autowired private MockMvc mockMvc;
    @MockBean private ReminderActionLinks links;

    @Test
    void onlyTheSuperAdminMayTakeOrReplaceTheWholeDatabase() throws Exception {
        mockMvc.perform(post("/api/admin/db/restore").param("filename", "a.dump").param("otp", "1")
                .with(user("admin@ebee.test").roles("ADMIN"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/db/backups/a.dump").param("otp", "1")
                .with(user("admin@ebee.test").roles("ADMIN"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/db/backups")
                .with(user("admin@ebee.test").roles("ADMIN"))).andExpect(status().isOk());
    }

    @Test
    void theFeedOfAllDeliveriesIsForTheOffice() {
        assertThat(new TopicAuthorizationRegistry().getAllowedRoles("/topic/deliveries").orElseThrow())
                .containsExactlyInAnyOrder(RoleType.ADMIN, RoleType.SUPER_ADMIN);
    }

    @Test
    void openingAReminderLinkChangesNothingUntilThePageSendsItself() throws Exception {
        when(links.perform("abc")).thenReturn(
                new ReminderActionLinks.Outcome(ReminderActionLinks.Action.DONE, "Pay supplier", 15));

        mockMvc.perform(get("/api/reminder-actions/abc")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("method=\"post\"")));
        verify(links, never()).perform(any());

        mockMvc.perform(post("/api/reminder-actions/abc")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("marked as complete")));
    }
}
