package org.studentdiscounts.antifraud.botscoring;

import java.time.Duration;
import java.util.List;

final class TestProperties {
  private TestProperties() {}

  static BotScoringProperties botScoring() {
    return new BotScoringProperties(
        true,
        "test-token-secret-with-at-least-32-bytes",
        "test-ip-salt-with-at-least-32-bytes-long",
        List.of("127.0.0.1/32", "10.0.0.0/8"),
        Duration.ofDays(30),
        Duration.ofDays(7),
        Duration.ofHours(24),
        0.3,
        100,
        new BotScoringProperties.Velocity(Duration.ofSeconds(60), 60),
        new BotScoringProperties.Reputation(
            Duration.ofMinutes(60), Duration.ofMinutes(15), 300, 1200, 8, 60, 100, 30, 25, 0, 15),
        new BotScoringProperties.Weights(50, 30, 25, 10, 10, 30, 63, 25, 90));
  }
}
