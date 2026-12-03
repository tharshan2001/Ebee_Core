package com.ebee.assistant.dto;

import java.util.List;

public record AssistantHomeResponse(boolean enabled, List<AssistantSuggestion> suggestions) {
}
