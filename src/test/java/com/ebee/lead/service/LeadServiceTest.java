package com.ebee.lead.service;

import com.ebee.agent.entity.Agent;
import com.ebee.agent.repository.AgentRepository;
import com.ebee.common.security.SecurityService;
import com.ebee.lead.dto.CreateLeadRequest;
import com.ebee.lead.entity.Lead;
import com.ebee.lead.repository.LeadRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeadServiceTest {

    @Mock private LeadRepository leadRepository;
    @Mock private AgentRepository agentRepository;
    @Mock private SecurityService securityService;
    @InjectMocks private LeadService service;

    private final UUID userId = UUID.randomUUID();
    private final UUID myAgentId = UUID.randomUUID();
    private final UUID otherAgentId = UUID.randomUUID();

    private void signedInAsAgent() {
        Agent me = new Agent();
        me.setId(myAgentId);
        when(securityService.isAdmin()).thenReturn(false);
        when(securityService.getCurrentUserId()).thenReturn(userId);
        when(agentRepository.findByUserId(userId)).thenReturn(Optional.of(me));
    }

    private Lead leadOf(UUID agentId) {
        Lead lead = new Lead();
        lead.setId(UUID.randomUUID());
        lead.setAgentId(agentId);
        when(leadRepository.findById(lead.getId())).thenReturn(Optional.of(lead));
        when(leadRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        return lead;
    }

    @Test
    void agentCannotReadAnotherAgentsLead() {
        signedInAsAgent();
        Lead lead = leadOf(otherAgentId);
        assertThatThrownBy(() -> service.getLeadById(lead.getId())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void agentCanReadTheirOwnLead() {
        signedInAsAgent();
        Lead lead = leadOf(myAgentId);
        assertThat(service.getLeadById(lead.getId()).getAgentId()).isEqualTo(myAgentId);
    }

    @Test
    void agentCannotListAnotherAgentsLeads() {
        signedInAsAgent();
        assertThatThrownBy(() -> service.getLeadsByAgentId(otherAgentId)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void agentCannotConvertAnotherAgentsLead() {
        signedInAsAgent();
        Lead lead = leadOf(otherAgentId);
        assertThatThrownBy(() -> service.convertLead(lead.getId(), UUID.randomUUID())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void adminCanReadAnyLead() {
        when(securityService.isAdmin()).thenReturn(true);
        Lead lead = leadOf(otherAgentId);
        assertThat(service.getLeadById(lead.getId()).getAgentId()).isEqualTo(otherAgentId);
    }

    @Test
    void anAgentFilesLeadsUnderTheirOwnRecordWhateverTheRequestSays() {
        signedInAsAgent();
        when(leadRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        CreateLeadRequest request = new CreateLeadRequest();
        request.setAgentId(otherAgentId);
        request.setAgentName("A");
        request.setCustomerName("C");
        request.setPhone("0771234567");
        request.setProductInterest("Rice cooker");
        assertThat(service.createLead(request).getAgentId()).isEqualTo(myAgentId);
    }

    @Test
    void aSignedInUserWithoutAnAgentRecordIsRefused() {
        when(securityService.isAdmin()).thenReturn(false);
        when(securityService.getCurrentUserId()).thenReturn(userId);
        when(agentRepository.findByUserId(userId)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getLeadsByAgentId(myAgentId)).isInstanceOf(AccessDeniedException.class);
    }
}
