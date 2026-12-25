package org.studentdiscounts.antifraud.botscoring;

import java.util.EnumSet;
import java.util.Set;

public class BotScorer {
  private final BotScoringProperties.Weights weights;
  private final int velocityThreshold;

  public BotScorer(BotScoringProperties properties) {
    this.weights = properties.weights();
    this.velocityThreshold = properties.velocity().threshold();
  }

  public record Observation(
      TransportSignals transport,
      ClientSignals client,
      VisitorTokens.State token,
      long velocity,
      int reputation,
      boolean decoyHit) {}

  public record Verdict(int score, boolean confirmed, Set<BotReason> reasons) {
    public BotBand band() {
      return BotBand.of(score);
    }
  }

  public Verdict score(Observation observation) {
    Set<BotReason> reasons = EnumSet.noneOf(BotReason.class);
    TransportSignals transport = observation.transport();
    ClientSignals client = observation.client();
    int score = 0;
    if (transport.knownAutomation()) {
      score += weights.knownAutomation();
      reasons.add(BotReason.KNOWN_AUTOMATION);
    }
    if (transport.headless()) reasons.add(BotReason.HEADLESS_BROWSER);
    if (client.webdriver()) reasons.add(BotReason.WEBDRIVER);
    if (client.driverArtifact()) reasons.add(BotReason.DRIVER_ARTIFACT);
    if (client.automationScore() > 0) {
      score += weights.softAutomation() * client.automationScore();
      reasons.add(BotReason.SOFT_AUTOMATION);
    }
    int inconsistency = 100 - transport.headerConsistency();
    if (inconsistency > 0) {
      score += weights.headerInconsistency() * inconsistency / 100;
      reasons.add(BotReason.HEADER_INCONSISTENCY);
    }
    switch (observation.token()) {
      case FORGED -> {
        score += weights.tokenForged();
        reasons.add(BotReason.TOKEN_FORGED);
      }
      case ABSENT -> {
        score += weights.tokenMissing();
        reasons.add(BotReason.TOKEN_MISSING);
      }
      default -> {}
    }
    if (observation.velocity() > velocityThreshold) {
      score += weights.velocity();
      reasons.add(BotReason.HIGH_VELOCITY);
    }
    int reputation = weights.reputation() * observation.reputation() / 100;
    if (reputation > 0) {
      score += reputation;
      reasons.add(BotReason.IP_REPUTATION);
    }
    if (observation.decoyHit()) {
      score += weights.decoy();
      reasons.add(BotReason.DECOY);
    }
    boolean confirmed =
        reasons.stream().anyMatch(BotReason::confirming)
            || client.automationScore() >= ClientSignals.SOFT_AUTOMATION_CONFIRMS;
    int bounded = Math.max(0, Math.min(100, score));
    if (confirmed) bounded = Math.max(bounded, weights.confirmedFloor());
    return new Verdict(bounded, confirmed, Set.copyOf(reasons));
  }
}
