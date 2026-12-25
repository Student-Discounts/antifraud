package org.studentdiscounts.antifraud.botscoring;

import java.util.Map;

final class HeadlessUa {
  static final String FAMILY = "headless";
  private static final Map<String, String> NAMES =
      Map.of("headlesschrome/", FAMILY, "headlessfirefox/", FAMILY, "phantomjs/", FAMILY);

  private HeadlessUa() {}

  static boolean matches(String lowerCaseUserAgent) {
    return lowerCaseUserAgent != null
        && !NameMatch.firstBounded(lowerCaseUserAgent, NAMES).isEmpty();
  }
}
