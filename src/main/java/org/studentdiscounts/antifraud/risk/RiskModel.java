package org.studentdiscounts.antifraud.risk;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class RiskModel {
  private RiskModel() {}

  public enum Factor {
    DUPLICATES(25),
    CONDITIONS(20),
    EVIDENCE(20),
    AUTHOR_HISTORY(15),
    ACTUALITY(10),
    BEHAVIOUR(10);

    private final int maxContribution;

    Factor(int maxContribution) {
      this.maxContribution = maxContribution;
    }

    public int maxContribution() {
      return maxContribution;
    }
  }

  public enum Availability {
    AVAILABLE,
    PARTIAL,
    UNAVAILABLE
  }

  public enum Band {
    LOW,
    MEDIUM,
    HIGH;

    public static Band of(int score) {
      if (score >= 60) return HIGH;
      if (score >= 30) return MEDIUM;
      return LOW;
    }
  }

  public record TriggeredRule(String code, int points, Integer offerIndex, String detail) {}

  public record FactorResult(
      Factor factor,
      int contribution,
      int maxContribution,
      Availability availability,
      List<TriggeredRule> rules) {}

  public record Assessment(
      UUID id,
      UUID submissionId,
      UUID versionId,
      int versionNo,
      UUID authorId,
      int score,
      Band band,
      boolean partial,
      String rulesVersion,
      List<FactorResult> factors,
      Instant assessedAt) {}

  public record AuthorHistory(int rejectedRecently, int submissionsLastHour, int copiedFrom) {}

  public record DuplicateCandidate(UUID placeId, Set<String> reasons, int distanceMeters) {}

  public record DuplicateCheck(Availability availability, List<DuplicateCandidate> candidates) {
    public static DuplicateCheck unavailable() {
      return new DuplicateCheck(Availability.UNAVAILABLE, List.of());
    }
  }

  public record AuthorBotScore(
      Availability availability, boolean observed, int score, boolean confirmed) {
    public static AuthorBotScore unavailable() {
      return new AuthorBotScore(Availability.UNAVAILABLE, false, 0, false);
    }

    public static AuthorBotScore unobserved() {
      return new AuthorBotScore(Availability.AVAILABLE, false, 0, false);
    }
  }
}
