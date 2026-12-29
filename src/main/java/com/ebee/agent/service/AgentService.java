package com.ebee.agent.service;

import com.ebee.agent.dto.AgentRequest;
import com.ebee.agent.dto.AgentResponse;
import com.ebee.agent.dto.AgentUpdateRequest;
import com.ebee.agent.dto.AgentWithCredentialsResponse;
import com.ebee.agent.enums.AgentCommissionType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import java.util.List;
import java.util.UUID;

public interface AgentService {

    AgentWithCredentialsResponse createAgent(AgentRequest request, boolean createdByAdmin);

    AgentResponse approveAgent(UUID id);

    AgentResponse rejectAgent(UUID id);

    AgentResponse activateAgent(UUID id);

    AgentResponse deactivateAgent(UUID id);

    AgentResponse getAgentById(UUID id);

    AgentResponse getAgentByUserId(UUID userId);

    /** The agent record of the signed-in user. */
    AgentResponse getMyAgent();

    /** Remembers the signed-in agent's phone, so alerts about their orders reach it. */
    void registerDeviceToken(String fcmToken);

    List<AgentResponse> getAllAgents();

    /** The office's agent list. {@code search} and {@code active} may each be null. */
    Page<AgentResponse> listAgents(String search, Boolean active, Pageable pageable);

    com.ebee.agent.dto.AgentCounts getCounts();

    List<AgentResponse> searchAgents(String search);

    AgentResponse updateAgent(UUID id, AgentUpdateRequest request);

    AgentResponse getAgentByAgentCode(String agentCode);

    void deleteAgent(UUID id);

    AgentResponse updateCommissionRate(UUID id, java.math.BigDecimal commissionRate, AgentCommissionType commissionType);

    void resetPassword(UUID id);
}
