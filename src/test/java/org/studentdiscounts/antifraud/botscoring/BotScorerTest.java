package org.studentdiscounts.antifraud.botscoring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.studentdiscounts.antifraud.botscoring.VisitorTokens.State;

class BotScorerTest {
  private static final TransportSignals BROWSER =
      new TransportSignals("hash", "chrome", false, false, 100);
  private static final TransportSignals CURL =
      new TransportSignals("hash", "curl", true, false, 50);
  private final BotScorer scorer = new BotScorer(TestProperties.botScoring());

  @Test
  void humanWithValidTokenScoresZero() {
    BotScorer.Verdict verdict = score(BROWSER, ClientSignals.absent(), State.VALID, 10, 0, false);
    assertThat(verdict.score()).isZero();
    assertThat(verdict.confirmed()).isFalse();
    assertThat(verdict.reasons()).isEmpty();
    assertThat(verdict.band()).isEqualTo(BotBand.CLEAN);
  }

  @Test
  void hardEvidenceConfirmsAutomationAndLiftsScoreToTheFloor() {
    BotScorer.Verdict script = score(CURL, ClientSignals.absent(), State.ABSENT, 1, 0, false);
    assertThat(script.confirmed()).isTrue();
    assertThat(script.score()).isEqualTo(90);
    assertThat(script.reasons())
        .containsExactlyInAnyOrder(
            BotReason.KNOWN_AUTOMATION, BotReason.HEADER_INCONSISTENCY, BotReason.TOKEN_MISSING);

    assertThat(
            score(BROWSER, ClientSignals.of(true, false, 0, "ab"), State.VALID, 1, 0, false)
                .reasons())
        .containsExactly(BotReason.WEBDRIVER);
    assertThat(
            score(BROWSER, ClientSignals.of(false, true, 0, "ab"), State.VALID, 1, 0, false)
                .confirmed())
        .isTrue();
    assertThat(score(BROWSER, ClientSignals.absent(), State.FORGED, 1, 0, false).confirmed())
        .isTrue();
    assertThat(
            score(
                    new TransportSignals("hash", "headless", false, true, 100),
                    ClientSignals.absent(),
                    State.VALID,
                    1,
                    0,
                    false)
                .reasons())
        .containsExactly(BotReason.HEADLESS_BROWSER);
  }

  @Test
  void softSignalsAddUpWithoutConfirmingAlone() {
    BotScorer.Verdict oneSoft =
        score(BROWSER, ClientSignals.of(false, false, 1, "ab"), State.ABSENT, 1, 0, false);
    assertThat(oneSoft.confirmed()).isFalse();
    assertThat(oneSoft.score()).isEqualTo(20);
    assertThat(
            score(BROWSER, ClientSignals.of(false, false, 2, "ab"), State.VALID, 1, 0, false)
                .confirmed())
        .isTrue();

    BotScorer.Verdict noisy = score(BROWSER, ClientSignals.absent(), State.VALID, 61, 50, true);
    assertThat(noisy.confirmed()).isFalse();
    assertThat(noisy.score()).isEqualTo(30 + 31 + 25);
    assertThat(score(BROWSER, ClientSignals.absent(), State.VALID, 61, 50, false).score())
        .isEqualTo(30 + 31);
    assertThat(noisy.reasons())
        .containsExactlyInAnyOrder(
            BotReason.HIGH_VELOCITY, BotReason.IP_REPUTATION, BotReason.DECOY);
  }

  @Test
  void sharedAddressCaughtByTrapAloneStaysBelowSuspicious() {
    BotScorer.Verdict neighbour = score(BROWSER, ClientSignals.absent(), State.VALID, 1, 0, true);
    assertThat(neighbour.score()).isEqualTo(25);
    assertThat(neighbour.band()).isEqualTo(BotBand.CLEAN);
    assertThat(neighbour.reasons()).containsExactly(BotReason.DECOY);
  }

  @Test
  void velocityIsCountedOnlyAboveTheThreshold() {
    assertThat(score(BROWSER, ClientSignals.absent(), State.VALID, 60, 0, false).score()).isZero();
    assertThat(score(BROWSER, ClientSignals.absent(), State.VALID, 61, 0, false).score())
        .isEqualTo(30);
  }

  private BotScorer.Verdict score(
      TransportSignals transport,
      ClientSignals client,
      State token,
      long velocity,
      int reputation,
      boolean decoy) {
    return scorer.score(
        new BotScorer.Observation(transport, client, token, velocity, reputation, decoy));
  }
}
