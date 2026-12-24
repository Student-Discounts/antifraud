package org.studentdiscounts.antifraud.botscoring;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

public class TransportInspector {
  private static final Pattern BOT_TOKEN = Pattern.compile("[a-z]{2}[Bb]ot([/;)\\s,+-]|$)");
  private static final int USER_AGENT_SCAN_LIMIT = 512;
  private final ClientAddress clientAddress;
  private final byte[] salt;

  public TransportInspector(BotScoringProperties properties) {
    this.clientAddress = new ClientAddress(properties.trustedProxies());
    this.salt = properties.ipHashSalt().getBytes(StandardCharsets.UTF_8);
  }

  public TransportSignals inspect(HttpServletRequest request) {
    String userAgent = request.getHeader("User-Agent");
    String head = scanHead(userAgent);
    String family = userAgentFamily(head);
    return new TransportSignals(
        ipHash(clientAddress.resolve(request)),
        family,
        CrawlerRegistry.isKnownAutomation(family) || "bot".equals(family),
        HeadlessUa.FAMILY.equals(family),
        headerConsistency(request, userAgent));
  }

  public String clientIpHash(HttpServletRequest request) {
    return ipHash(clientAddress.resolve(request));
  }

  static String userAgentFamily(String head) {
    if (head == null || head.isBlank()) return "";
    String lower = head.toLowerCase(Locale.ROOT);
    String crawler = CrawlerRegistry.match(lower);
    if (!crawler.isEmpty()) return crawler;
    if (HeadlessUa.matches(lower)) return HeadlessUa.FAMILY;
    if (lower.contains("bot/")
        || BOT_TOKEN.matcher(head).find()
        || lower.contains("crawler")
        || lower.contains("spider")) return "bot";
    if (lower.contains("yabrowser/")) return "yandex-browser";
    if (lower.contains("edg/")) return "edge";
    if (lower.contains("opr/") || lower.contains("opera")) return "opera";
    if (lower.contains("firefox/")) return "firefox";
    if (lower.contains("chrome/")) return "chrome";
    if (lower.contains("safari/")) return "safari";
    return "other";
  }

  static int headerConsistency(HttpServletRequest request, String userAgent) {
    int score = 100;
    if (blank(request.getHeader("Accept"))) score -= 30;
    if (blank(request.getHeader("Accept-Language"))) score -= 30;
    if (blank(request.getHeader("Accept-Encoding"))) score -= 20;
    if (blank(userAgent)) score -= 20;
    return Math.max(0, score);
  }

  private static String scanHead(String userAgent) {
    if (userAgent == null) return "";
    if (userAgent.length() <= USER_AGENT_SCAN_LIMIT) return userAgent;
    for (int i = USER_AGENT_SCAN_LIMIT - 1; i > 0; i--) {
      if (NameMatch.isDelimiter(userAgent.charAt(i))) return userAgent.substring(0, i);
    }
    return userAgent.substring(0, USER_AGENT_SCAN_LIMIT);
  }

  private String ipHash(String ip) {
    if (ip.isEmpty()) return "";
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      digest.update(salt);
      return HexFormat.of().formatHex(digest.digest(ip.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  private static boolean blank(String value) {
    return value == null || value.isBlank();
  }
}
