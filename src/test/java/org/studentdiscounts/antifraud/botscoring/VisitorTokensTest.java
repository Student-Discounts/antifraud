package org.studentdiscounts.antifraud.botscoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class VisitorTokensTest {
  private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
  private final VisitorTokens tokens = at(NOW);

  @Test
  void issuedTokenIdentifiesTheSameVisitor() {
    UUID visitor = UUID.randomUUID();
    VisitorTokens.Issued issued = tokens.issue(visitor);
    assertThat(issued.visitorId()).isEqualTo(visitor);
    assertThat(issued.expiresIn()).isEqualTo(Duration.ofDays(30).toSeconds());
    assertThat(tokens.verify(issued.token()))
        .isEqualTo(new VisitorTokens.Verified(VisitorTokens.State.VALID, visitor));
    assertThat(tokens.issue(null).visitorId()).isNotNull();
  }

  @Test
  void tamperedOrForeignTokensAreForged() {
    String token = tokens.issue(UUID.randomUUID()).token();
    String otherVisitor = token.replaceFirst("v1\\.[0-9a-f-]+\\.", "v1." + UUID.randomUUID() + ".");
    VisitorTokens foreign =
        new VisitorTokens(
            new BotScoringProperties(
                true,
                "another-secret-that-is-at-least-32-bytes",
                "test-ip-salt-with-at-least-32-bytes-long",
                null,
                Duration.ofDays(30),
                Duration.ofDays(7),
                Duration.ofDays(1),
                0.3,
                10,
                TestProperties.botScoring().velocity(),
                TestProperties.botScoring().reputation(),
                TestProperties.botScoring().weights()),
            Clock.fixed(NOW, ZoneOffset.UTC));

    assertThat(tokens.verify(otherVisitor).state()).isEqualTo(VisitorTokens.State.FORGED);
    assertThat(tokens.verify(foreign.issue(null).token()).state())
        .isEqualTo(VisitorTokens.State.FORGED);
    assertThat(tokens.verify("v1.garbage").state()).isEqualTo(VisitorTokens.State.FORGED);
    assertThat(tokens.verify(token + "x").state()).isEqualTo(VisitorTokens.State.FORGED);
    assertThat(tokens.verify(null).state()).isEqualTo(VisitorTokens.State.ABSENT);
    assertThat(tokens.verify(" ").state()).isEqualTo(VisitorTokens.State.ABSENT);
  }

  @Test
  void oldTokensExpireButKeepTheirVisitor() {
    UUID visitor = UUID.randomUUID();
    String token = at(NOW.minus(Duration.ofDays(31))).issue(visitor).token();
    assertThat(tokens.verify(token))
        .isEqualTo(new VisitorTokens.Verified(VisitorTokens.State.EXPIRED, visitor));
    assertThat(tokens.verify(token).identifiesVisitor()).isFalse();
  }

  private static VisitorTokens at(Instant instant) {
    return new VisitorTokens(TestProperties.botScoring(), Clock.fixed(instant, ZoneOffset.UTC));
  }
}
