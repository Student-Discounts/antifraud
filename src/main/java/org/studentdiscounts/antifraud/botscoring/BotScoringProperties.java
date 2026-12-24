package org.studentdiscounts.antifraud.botscoring;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("antifraud.bot-scoring")
public record BotScoringProperties(
    boolean enabled,
    String tokenSecret,
    String ipHashSalt,
    List<String> trustedProxies,
    Duration tokenTtl,
    Duration profileTtl,
    Duration decoyTtl,
    double profileSmoothing,
    int indexSize,
    Velocity velocity,
    Reputation reputation,
    Weights weights) {
  public static final int MINIMUM_SECRET_BYTES = 32;

  public BotScoringProperties {
    if (enabled) {
      requireSecret("token-secret", tokenSecret);
      requireSecret("ip-hash-salt", ipHashSalt);
    }
    trustedProxies = trustedProxies == null ? List.of() : List.copyOf(trustedProxies);
  }

  private static void requireSecret(String name, String value) {
    if (value == null || value.getBytes(StandardCharsets.UTF_8).length < MINIMUM_SECRET_BYTES) {
      throw new IllegalStateException(
          "antifraud.bot-scoring." + name + " must hold at least 32 bytes");
    }
  }

  public record Velocity(Duration window, int threshold) {}

  public record Reputation(
      Duration window,
      Duration bucket,
      int velocityThreshold,
      int velocityScale,
      int distinctThreshold,
      int distinctScale,
      int velocityWeight,
      int distinctWeight,
      int automationWeight,
      int decoyWeight,
      int headerWeight) {
    public int buckets() {
      return (int) Math.max(1, window.toMillis() / bucket.toMillis()) + 1;
    }
  }

  public record Weights(
      int knownAutomation,
      int headerInconsistency,
      int tokenForged,
      int tokenMissing,
      int softAutomation,
      int velocity,
      int reputation,
      int decoy,
      int confirmedFloor) {}
}
