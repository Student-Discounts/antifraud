package org.studentdiscounts.antifraud.risk;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.transaction.support.TransactionTemplate;
import org.studentdiscounts.antifraud.risk.RiskModel.Assessment;
import org.studentdiscounts.antifraud.risk.RiskModel.AuthorBotScore;
import org.studentdiscounts.antifraud.risk.RiskModel.DuplicateCheck;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public class RiskAssessor {
  static final String ASSESSED = "RiskAssessed";
  static final String PRODUCER = "antifraud";
  private static final Logger LOG = LoggerFactory.getLogger(RiskAssessor.class);
  private final RiskStore store;
  private final RiskRules rules;
  private final DuplicateProbe duplicates;
  private final AuthorBehaviour behaviour;
  private final TransactionTemplate transactions;
  private final ObjectMapper json;
  private final MeterRegistry meters;
  private final Clock clock;

  public RiskAssessor(
      RiskStore store,
      RiskRules rules,
      DuplicateProbe duplicates,
      AuthorBehaviour behaviour,
      TransactionTemplate transactions,
      ObjectMapper json,
      MeterRegistry meters,
      Clock clock) {
    this.store = store;
    this.rules = rules;
    this.duplicates = duplicates;
    this.behaviour = behaviour;
    this.transactions = transactions;
    this.json = json;
    this.meters = meters;
    this.clock = clock;
  }

  public void handle(String message) {
    SubmissionEvents.Envelope envelope;
    try {
      envelope = SubmissionEvents.envelope(json.readTree(message));
    } catch (JacksonException | IllegalArgumentException | java.time.DateTimeException malformed) {
      meters.counter("antifraud.risk.events.rejected").increment();
      LOG.warn("Skipped malformed submission event: {}", malformed.getMessage());
      return;
    }
    MDC.put("correlationId", envelope.correlationId());
    try {
      switch (envelope.eventType()) {
        case SubmissionEvents.SUBMITTED, SubmissionEvents.VERSION_CREATED -> assess(envelope);
        case SubmissionEvents.STATUS_CHANGED -> recordStatus(envelope);
        default ->
            transactions.executeWithoutResult(
                status -> store.markProcessed(envelope.eventId(), clock.instant()));
      }
    } finally {
      MDC.remove("correlationId");
    }
  }

  private void assess(SubmissionEvents.Envelope envelope) {
    if (store.processed(envelope.eventId())) return;
    SubmissionVersion version;
    try {
      version = SubmissionEvents.version(envelope);
    } catch (IllegalArgumentException | java.time.DateTimeException malformed) {
      meters.counter("antifraud.risk.events.rejected").increment();
      LOG.warn("Skipped submission version without required data: {}", malformed.getMessage());
      transactions.executeWithoutResult(
          status -> store.markProcessed(envelope.eventId(), clock.instant()));
      return;
    }
    DuplicateCheck duplicateCheck = duplicates.check(version.payload());
    AuthorBotScore botScore = behaviour.botScore(version.authorId());
    Assessment assessment =
        transactions.execute(status -> {
          Instant now = clock.instant();
          if (!store.markProcessed(envelope.eventId(), now)) return null;
          store.recordVersion(version);
          if (store.assessed(version.versionId())) return null;
          Assessment result =
              rules.assess(version, store.history(version, now), duplicateCheck, botScore);
          store.save(result);
          store.enqueue(result.submissionId().toString(), assessedEvent(result, envelope), now);
          return result;
        });
    if (assessment != null) {
      meters.counter("antifraud.risk.assessments", "band", assessment.band().name()).increment();
      LOG.info(
          "Assessed submission {} version {}: score {} ({})",
          assessment.submissionId(),
          assessment.versionNo(),
          assessment.score(),
          assessment.band());
    }
  }

  private void recordStatus(SubmissionEvents.Envelope envelope) {
    JsonNode data = envelope.data();
    String toStatus = data.path("toStatus").asString("");
    String submission = data.path("submissionId").asString("");
    transactions.executeWithoutResult(status -> {
      if (!store.markProcessed(envelope.eventId(), clock.instant())) return;
      if (!toStatus.isEmpty() && !submission.isEmpty()) {
        store.recordStatus(UUID.fromString(submission), toStatus, envelope.occurredAt());
      }
    });
  }

  private String assessedEvent(Assessment assessment, SubmissionEvents.Envelope source) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("submissionId", assessment.submissionId());
    data.put("versionId", assessment.versionId());
    data.put("versionNo", assessment.versionNo());
    data.put("authorId", assessment.authorId());
    data.put("score", assessment.score());
    data.put("band", assessment.band());
    data.put("partial", assessment.partial());
    data.put("rulesVersion", assessment.rulesVersion());
    data.put("factors", assessment.factors());
    data.put("assessedAt", assessment.assessedAt());
    Map<String, Object> event = new LinkedHashMap<>();
    event.put("eventId", UUID.randomUUID());
    event.put("eventType", ASSESSED);
    event.put("schemaVersion", 1);
    event.put("producer", PRODUCER);
    event.put("occurredAt", assessment.assessedAt());
    event.put(
        "correlationId",
        source.correlationId().isEmpty() ? assessment.id().toString() : source.correlationId());
    event.put("data", data);
    return json.writeValueAsString(event);
  }
}
