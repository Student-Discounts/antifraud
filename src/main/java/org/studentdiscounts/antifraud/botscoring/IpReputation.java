package org.studentdiscounts.antifraud.botscoring;

public final class IpReputation {
  private IpReputation() {}

  public static int of(IpWindow window, BotScoringProperties.Reputation settings) {
    long count = window.count();
    double velocity = fraction(count, settings.velocityThreshold(), settings.velocityScale());
    double distinct =
        fraction(window.distinctVisitors(), settings.distinctThreshold(), settings.distinctScale());
    double automationShare = share(window.automationCount(), count);
    double decoy = window.decoyCount() > 0 ? 1.0 : 0.0;
    double headerInconsistency =
        count <= 0 ? 0.0 : clamp((100.0 - (double) window.headerConsistencySum() / count) / 100.0);
    double weighted =
        settings.velocityWeight() * velocity
            + settings.distinctWeight() * distinct
            + settings.automationWeight() * automationShare
            + settings.decoyWeight() * decoy
            + settings.headerWeight() * headerInconsistency;
    return (int) Math.max(0, Math.min(100, Math.round(weighted)));
  }

  private static double share(long part, long total) {
    return total <= 0 ? 0.0 : clamp((double) part / total);
  }

  private static double fraction(long value, int threshold, int scale) {
    if (scale <= 0) return value > threshold ? 1.0 : 0.0;
    double over = value - threshold;
    return over <= 0 ? 0.0 : Math.min(1.0, over / scale);
  }

  private static double clamp(double value) {
    return Math.max(0.0, Math.min(1.0, value));
  }
}
