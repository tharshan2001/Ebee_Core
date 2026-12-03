package com.ebee.assistant.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Mr. Buzz settings. Off unless switched on. */
@ConfigurationProperties(prefix = "app.assistant")
public record AssistantProperties(boolean enabled) {
}
