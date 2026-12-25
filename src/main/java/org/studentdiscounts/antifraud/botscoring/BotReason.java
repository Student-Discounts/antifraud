package org.studentdiscounts.antifraud.botscoring;

public enum BotReason {
  KNOWN_AUTOMATION(true),
  HEADLESS_BROWSER(true),
  WEBDRIVER(true),
  DRIVER_ARTIFACT(true),
  SOFT_AUTOMATION(false),
  TOKEN_FORGED(true),
  TOKEN_MISSING(false),
  HEADER_INCONSISTENCY(false),
  HIGH_VELOCITY(false),
  IP_REPUTATION(false),
  DECOY(false);

  private final boolean confirming;

  BotReason(boolean confirming) {
    this.confirming = confirming;
  }

  public boolean confirming() {
    return confirming;
  }
}
