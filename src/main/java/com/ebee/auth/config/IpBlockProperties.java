package com.ebee.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** Settings for blocking IPs that keep hitting public endpoints. */
@ConfigurationProperties(prefix = "rate-limiting.block")
public record IpBlockProperties(Boolean enabled, Boolean logOnly, Integer strikesToBlock, Integer strikeWindowMinutes,
                                Integer failedLoginsToBlock, Integer badWebhookSignaturesToBlock,
                                List<Integer> blockMinutes, List<String> allowlist) {

    public IpBlockProperties {
        enabled = enabled == null || enabled;
        logOnly = logOnly != null && logOnly;
        strikesToBlock = strikesToBlock != null ? strikesToBlock : 5;
        strikeWindowMinutes = strikeWindowMinutes != null ? strikeWindowMinutes : 60;
        failedLoginsToBlock = failedLoginsToBlock != null ? failedLoginsToBlock : 20;
        badWebhookSignaturesToBlock = badWebhookSignaturesToBlock != null ? badWebhookSignaturesToBlock : 10;
        blockMinutes = blockMinutes != null && !blockMinutes.isEmpty() ? List.copyOf(blockMinutes) : List.of(15, 60, 1440);
        allowlist = allowlist != null ? List.copyOf(allowlist) : List.of();
    }
}
