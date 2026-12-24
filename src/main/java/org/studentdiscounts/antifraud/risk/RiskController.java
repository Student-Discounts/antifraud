package org.studentdiscounts.antifraud.risk;

import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.studentdiscounts.antifraud.api.ApiException;
import org.studentdiscounts.antifraud.risk.RiskModel.Assessment;

@RestController
@ConditionalOnBooleanProperty(name = "antifraud.risk.enabled", matchIfMissing = true)
public class RiskController {
  private final RiskStore store;

  public RiskController(RiskStore store) {
    this.store = store;
  }

  @GetMapping("/api/v1/antifraud/moderation/assessments/{submissionId}")
  Assessment latest(
      @PathVariable UUID submissionId, @RequestParam(required = false) UUID versionId) {
    return store
        .latest(submissionId, versionId)
        .orElseThrow(() -> new ApiException(404, "ASSESSMENT_NOT_FOUND"));
  }
}
