package org.studentdiscounts.antifraud.botscoring;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class IpReputationTest {
  private final BotScoringProperties.Reputation settings = TestProperties.botScoring().reputation();

  @Test
  void campusNetworkWithManyStudentsStaysClean() {
    assertThat(IpReputation.of(new IpWindow(250, 8, 0, 0, 250 * 100L), settings)).isZero();
  }

  @Test
  void floodFromOneAddressRaisesReputationGradually() {
    assertThat(IpReputation.of(new IpWindow(900, 1, 0, 0, 900 * 100L), settings)).isEqualTo(50);
    assertThat(IpReputation.of(new IpWindow(1500, 1, 0, 0, 1500 * 100L), settings)).isEqualTo(100);
  }

  @Test
  void automationShareAndBrokenHeadersContributeButDecoyIsScoredOnlyOnce() {
    assertThat(IpReputation.of(new IpWindow(10, 1, 10, 0, 10 * 50L), settings)).isEqualTo(25 + 8);
    assertThat(IpReputation.of(new IpWindow(10, 1, 0, 1, 10 * 100L), settings)).isZero();
    assertThat(IpReputation.of(new IpWindow(100, 68, 0, 0, 100 * 100L), settings)).isEqualTo(30);
    assertThat(IpReputation.of(IpWindow.EMPTY, settings)).isZero();
  }
}
