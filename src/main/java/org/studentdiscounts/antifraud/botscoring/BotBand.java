package org.studentdiscounts.antifraud.botscoring;

public enum BotBand {
  CLEAN,
  SUSPICIOUS,
  BOT,
  HIGH;

  public static BotBand of(int score) {
    if (score >= 80) return HIGH;
    if (score >= 50) return BOT;
    if (score >= 30) return SUSPICIOUS;
    return CLEAN;
  }
}
