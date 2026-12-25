package org.studentdiscounts.antifraud.risk;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.studentdiscounts.antifraud.risk.RiskModel.Assessment;
import org.studentdiscounts.antifraud.risk.RiskModel.AuthorHistory;
import org.studentdiscounts.antifraud.risk.RiskModel.Band;
import org.studentdiscounts.antifraud.risk.RiskModel.FactorResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

public class RiskStore {
  private static final TypeReference<List<FactorResult>> FACTORS = new TypeReference<>() {};
  private final NamedParameterJdbcTemplate jdbc;
  private final ObjectMapper json;

  public RiskStore(NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  public record PendingEvent(UUID id, String key, String payload) {}

  public boolean processed(UUID eventId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM processed_events WHERE event_id=:id)",
            new MapSqlParameterSource("id", eventId),
            Boolean.class));
  }

  public boolean markProcessed(UUID eventId, Instant now) {
    return jdbc.update(
            "INSERT INTO processed_events(event_id,processed_at) VALUES (:id,:now)"
                + " ON CONFLICT DO NOTHING",
            new MapSqlParameterSource("id", eventId).addValue("now", Timestamp.from(now)))
        == 1;
  }

  public void recordVersion(SubmissionVersion version) {
    var params =
        new MapSqlParameterSource()
            .addValue("submission", version.submissionId())
            .addValue("version", version.versionId())
            .addValue("versionNo", version.versionNo())
            .addValue("author", version.authorId())
            .addValue("content", version.contentSha256())
            .addValue("at", Timestamp.from(version.occurredAt()));
    jdbc.update(
        "INSERT INTO submission_authors(submission_id,author_id,first_submitted_at)"
            + " VALUES (:submission,:author,:at) ON CONFLICT DO NOTHING",
        params);
    jdbc.update(
        "INSERT INTO submitted_versions"
            + "(version_id,submission_id,author_id,version_no,content_sha256,occurred_at)"
            + " VALUES (:version,:submission,:author,:versionNo,:content,:at)"
            + " ON CONFLICT DO NOTHING",
        params);
  }

  public void recordStatus(UUID submissionId, String status, Instant at) {
    jdbc.update(
        "UPDATE submission_authors SET status=:status,status_changed_at=:at"
            + " WHERE submission_id=:id",
        new MapSqlParameterSource("id", submissionId)
            .addValue("status", status)
            .addValue("at", Timestamp.from(at)));
  }

  public boolean assessed(UUID versionId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM risk_assessments WHERE version_id=:id)",
            new MapSqlParameterSource("id", versionId),
            Boolean.class));
  }

  public AuthorHistory history(SubmissionVersion version, Instant now) {
    var params =
        new MapSqlParameterSource()
            .addValue("author", version.authorId())
            .addValue("content", version.contentSha256())
            .addValue(
                "rejectedSince",
                Timestamp.from(now.minus(Duration.ofDays(RiskRules.RECENT_REJECTIONS_DAYS))))
            .addValue("hourAgo", Timestamp.from(now.minus(Duration.ofHours(1))));
    return jdbc.queryForObject(
        """
        SELECT
          (SELECT count(*) FROM submission_authors
             WHERE author_id=:author AND status='REJECTED' AND status_changed_at>=:rejectedSince)
            AS rejected,
          (SELECT count(*) FROM submission_authors
             WHERE author_id=:author AND first_submitted_at>=:hourAgo) AS burst,
          (SELECT count(DISTINCT author_id) FROM submitted_versions
             WHERE content_sha256=:content AND author_id<>:author) AS copied
        """,
        params,
        (rs, row) ->
            new AuthorHistory(rs.getInt("rejected"), rs.getInt("burst"), rs.getInt("copied")));
  }

  public void save(Assessment assessment) {
    jdbc.update(
        """
        INSERT INTO risk_assessments
          (id,submission_id,version_id,version_no,author_id,score,band,partial,rules_version,
           factors,assessed_at)
        VALUES (:id,:submission,:version,:versionNo,:author,:score,:band,:partial,:rules,
          cast(:factors as jsonb),:at)
        """,
        new MapSqlParameterSource()
            .addValue("id", assessment.id())
            .addValue("submission", assessment.submissionId())
            .addValue("version", assessment.versionId())
            .addValue("versionNo", assessment.versionNo())
            .addValue("author", assessment.authorId())
            .addValue("score", assessment.score())
            .addValue("band", assessment.band().name())
            .addValue("partial", assessment.partial())
            .addValue("rules", assessment.rulesVersion())
            .addValue("factors", json.writeValueAsString(assessment.factors()))
            .addValue("at", Timestamp.from(assessment.assessedAt())));
  }

  public Optional<Assessment> latest(UUID submissionId, UUID versionId) {
    return jdbc
        .query(
            "SELECT * FROM risk_assessments WHERE submission_id=:submission"
                + " AND (cast(:version as uuid) IS NULL OR version_id=:version)"
                + " ORDER BY version_no DESC LIMIT 1",
            new MapSqlParameterSource("submission", submissionId).addValue("version", versionId),
            this::assessment)
        .stream()
        .findFirst();
  }

  public void enqueue(String key, String payload, Instant now) {
    jdbc.update(
        "INSERT INTO risk_outbox(id,event_key,payload,created_at) VALUES (:id,:key,:payload,:now)",
        new MapSqlParameterSource("id", UUID.randomUUID())
            .addValue("key", key)
            .addValue("payload", payload)
            .addValue("now", Timestamp.from(now)));
  }

  public List<PendingEvent> lockPending(int limit) {
    return jdbc.query(
        "SELECT id,event_key,payload FROM risk_outbox WHERE delivered_at IS NULL"
            + " ORDER BY created_at LIMIT :limit FOR UPDATE SKIP LOCKED",
        new MapSqlParameterSource("limit", limit),
        (rs, row) ->
            new PendingEvent(
                rs.getObject("id", UUID.class),
                rs.getString("event_key"),
                rs.getString("payload")));
  }

  public void markDelivered(UUID id, Instant now) {
    jdbc.update(
        "UPDATE risk_outbox SET delivered_at=:now WHERE id=:id",
        new MapSqlParameterSource("id", id).addValue("now", Timestamp.from(now)));
  }

  public long pendingCount() {
    Long count =
        jdbc.queryForObject(
            "SELECT count(*) FROM risk_outbox WHERE delivered_at IS NULL",
            new MapSqlParameterSource(),
            Long.class);
    return count == null ? 0 : count;
  }

  private Assessment assessment(ResultSet rs, int row) throws SQLException {
    return new Assessment(
        rs.getObject("id", UUID.class),
        rs.getObject("submission_id", UUID.class),
        rs.getObject("version_id", UUID.class),
        rs.getInt("version_no"),
        rs.getObject("author_id", UUID.class),
        rs.getInt("score"),
        Band.valueOf(rs.getString("band")),
        rs.getBoolean("partial"),
        rs.getString("rules_version"),
        json.readValue(rs.getString("factors"), FACTORS),
        rs.getTimestamp("assessed_at").toInstant());
  }
}
