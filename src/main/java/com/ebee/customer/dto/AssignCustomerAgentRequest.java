package com.ebee.customer.dto;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

/** Gives an agent access to a customer: the agent becomes the customer's owner for visibility. */
public record AssignCustomerAgentRequest(@NotNull UUID agentId) {
}
