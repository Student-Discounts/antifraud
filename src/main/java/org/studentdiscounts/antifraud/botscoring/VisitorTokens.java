package org.studentdiscounts.antifraud.botscoring;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public class VisitorTokens {
  private static final String VERSION = "v1";
  private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);
  private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
  private final SecretKeySpec key;
  private final Duration ttl;
  private final Clock clock;

  public VisitorTokens(BotScoringProperties properties, Clock clock) {
    this.key =
        new SecretKeySpec(properties.tokenSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    this.ttl = properties.tokenTtl();
    this.clock = clock;
  }

  public enum State {
    ABSENT,
    VALID,
    EXPIRED,
    FORGED
  }

  public record Issued(String token, UUID visitorId, long expiresIn) {}

  public record Verified(State state, UUID visitorId) {
    public boolean identifiesVisitor() {
      return state == State.VALID;
    }
  }

  public Issued issue(UUID visitorId) {
    UUID visitor = visitorId == null ? UUID.randomUUID() : visitorId;
    String unsigned = VERSION + "." + visitor + "." + clock.instant().getEpochSecond();
    return new Issued(unsigned + "." + sign(unsigned), visitor, ttl.toSeconds());
  }

  public Verified verify(String token) {
    if (token == null || token.isBlank()) return new Verified(State.ABSENT, null);
    String[] parts = token.split("\\.", -1);
    if (parts.length != 4 || !VERSION.equals(parts[0])) return new Verified(State.FORGED, null);
    String unsigned = parts[0] + "." + parts[1] + "." + parts[2];
    if (!MessageDigest.isEqual(
        sign(unsigned).getBytes(StandardCharsets.US_ASCII),
        parts[3].getBytes(StandardCharsets.US_ASCII))) {
      return new Verified(State.FORGED, null);
    }
    UUID visitor;
    long issuedAt;
    try {
      visitor = UUID.fromString(parts[1]);
      issuedAt = Long.parseLong(parts[2]);
    } catch (IllegalArgumentException malformed) {
      return new Verified(State.FORGED, null);
    }
    long now = clock.instant().getEpochSecond();
    boolean fresh = issuedAt <= now + CLOCK_SKEW.toSeconds() && now - issuedAt <= ttl.toSeconds();
    return new Verified(fresh ? State.VALID : State.EXPIRED, visitor);
  }

  private String sign(String unsigned) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(key);
      return ENCODER.encodeToString(mac.doFinal(unsigned.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException | InvalidKeyException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
