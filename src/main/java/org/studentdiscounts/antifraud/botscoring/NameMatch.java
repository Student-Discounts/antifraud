package org.studentdiscounts.antifraud.botscoring;

import java.util.Map;

final class NameMatch {
  private NameMatch() {}

  static String firstBounded(String haystack, Map<String, String> names) {
    String best = "";
    int bestAt = Integer.MAX_VALUE;
    int bestLength = 0;
    for (Map.Entry<String, String> name : names.entrySet()) {
      int at = boundedIndexOf(haystack, name.getKey());
      if (at < 0) continue;
      if (at < bestAt || (at == bestAt && name.getKey().length() > bestLength)) {
        bestAt = at;
        bestLength = name.getKey().length();
        best = name.getValue();
      }
    }
    return best;
  }

  static int boundedIndexOf(String haystack, String name) {
    int from = 0;
    while (true) {
      int at = haystack.indexOf(name, from);
      if (at < 0) return -1;
      if (leftBounded(haystack, at) && rightBounded(haystack, at + name.length(), name)) return at;
      from = at + 1;
    }
  }

  static boolean isDelimiter(char c) {
    return isLeftDelimiter(c) || c == '/';
  }

  private static boolean leftBounded(String haystack, int at) {
    return at == 0 || isLeftDelimiter(haystack.charAt(at - 1));
  }

  private static boolean rightBounded(String haystack, int end, String name) {
    if (isDelimiter(name.charAt(name.length() - 1))) return true;
    return end == haystack.length() || isDelimiter(haystack.charAt(end));
  }

  private static boolean isLeftDelimiter(char c) {
    return c == ' ' || c == '(' || c == ')' || c == ';' || c == ',' || c == '+';
  }
}
