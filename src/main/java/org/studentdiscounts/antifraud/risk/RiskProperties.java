package org.studentdiscounts.antifraud.risk;

import java.time.Duration;
import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("antifraud.risk")
public record RiskProperties(
    boolean enabled,
    String eventsTopic,
    String assessmentsTopic,
    String groupId,
    boolean localTopicsEnabled,
    String rulesVersion,
    ZoneId zone,
    String catalogBaseUrl,
    String botScoringBaseUrl,
    Duration httpTimeout,
    int outboxBatchSize) {}
