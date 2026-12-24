package org.studentdiscounts.antifraud.botscoring;

import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;

public record SubjectProfile(
    SubjectType subjectType,
    String subjectId,
    int score,
    BotBand band,
    boolean confirmed,
    int lastScore,
    int peakScore,
    long events,
    Map<String, Long> reasons,
    Map<String, Long> activity,
    Instant firstSeenAt,
    Instant lastSeenAt) {
  static SubjectProfile fromHash(
      SubjectType type, String subjectId, Map<String, String> hash, int confirmedFloor) {
    boolean confirmed = "1".equals(hash.get("confirmed"));
    int smoothed = number(hash.get("score"));
    int score = confirmed ? Math.max(smoothed, confirmedFloor) : smoothed;
    Map<String, Long> reasons = new TreeMap<>();
    Map<String, Long> activity = new TreeMap<>();
    hash.forEach((field, value) -> {
      if (field.startsWith("r:")) reasons.put(field.substring(2), (long) number(value));
      if (field.startsWith("t:")) activity.put(field.substring(2), (long) number(value));
    });
    return new SubjectProfile(
        type,
        subjectId,
        score,
        BotBand.of(score),
        confirmed,
        number(hash.get("last")),
        number(hash.get("peak")),
        number(hash.get("events")),
        reasons,
        activity,
        instant(hash.get("first")),
        instant(hash.get("seen")));
  }

  private static int number(String value) {
    if (value == null) return 0;
    try {
      return (int) Math.round(Double.parseDouble(value));
    } catch (NumberFormatException malformed) {
      return 0;
    }
  }

  private static Instant instant(String millis) {
    return millis == null ? null : Instant.ofEpochMilli(Long.parseLong(millis));
  }
}
