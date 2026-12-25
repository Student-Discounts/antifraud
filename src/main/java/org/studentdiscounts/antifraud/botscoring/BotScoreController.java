package org.studentdiscounts.antifraud.botscoring;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.studentdiscounts.antifraud.api.ApiException;

@RestController
@ConditionalOnBooleanProperty(name = "antifraud.bot-scoring.enabled", matchIfMissing = true)
@Validated
public class BotScoreController {
  private final ActivityStore store;

  public BotScoreController(ActivityStore store) {
    this.store = store;
  }

  public record Profiles(List<SubjectProfile> items) {}

  @GetMapping("/api/v1/antifraud/moderation/bot-scores/{subjectType}/{subjectId}")
  SubjectProfile profile(@PathVariable String subjectType, @PathVariable UUID subjectId) {
    return find(type(subjectType), subjectId);
  }

  @GetMapping("/api/v1/antifraud/moderation/bot-scores")
  Profiles highest(
      @RequestParam(defaultValue = "USER") SubjectType subjectType,
      @RequestParam(defaultValue = "50") @Min(0) @Max(100) int minScore,
      @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
    return new Profiles(store.highestScores(subjectType, minScore, limit));
  }

  @GetMapping("/internal/v1/bot-scores/users/{userId}")
  SubjectProfile internalUser(@PathVariable UUID userId) {
    return find(SubjectType.USER, userId);
  }

  private SubjectProfile find(SubjectType type, UUID subjectId) {
    return store
        .profile(type, subjectId.toString())
        .orElseThrow(() -> new ApiException(404, "SUBJECT_NOT_OBSERVED"));
  }

  private static SubjectType type(String path) {
    try {
      return SubjectType.fromPath(path);
    } catch (IllegalArgumentException unknown) {
      throw new ApiException(404, "NOT_FOUND");
    }
  }
}
