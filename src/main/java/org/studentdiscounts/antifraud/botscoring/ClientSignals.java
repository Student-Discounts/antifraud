package org.studentdiscounts.antifraud.botscoring;

public record ClientSignals(
    boolean webdriver, boolean driverArtifact, int automationScore, String fingerprint) {
  public static final int SOFT_AUTOMATION_CONFIRMS = 2;
  private static final ClientSignals ABSENT = new ClientSignals(false, false, 0, "");

  public static ClientSignals absent() {
    return ABSENT;
  }

  public static ClientSignals of(
      Boolean webdriver, Boolean driverArtifact, Integer automationScore, String fingerprint) {
    return new ClientSignals(
        Boolean.TRUE.equals(webdriver),
        Boolean.TRUE.equals(driverArtifact),
        automationScore == null ? 0 : Math.max(0, Math.min(16, automationScore)),
        fingerprint == null ? "" : fingerprint);
  }
}
