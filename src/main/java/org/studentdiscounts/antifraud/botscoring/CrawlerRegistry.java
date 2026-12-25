package org.studentdiscounts.antifraud.botscoring;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class CrawlerRegistry {
  private static final Map<String, String> TOKENS =
      Map.ofEntries(
          Map.entry("adsbot-google", "adsbot-google"),
          Map.entry("adsbot-google-mobile", "adsbot-google"),
          Map.entry("adsbot-google-mobile-apps", "adsbot-google"),
          Map.entry("storebot-google", "storebot-google"),
          Map.entry("google-inspectiontool", "google-inspectiontool"),
          Map.entry("googlebot-image", "googlebot-image"),
          Map.entry("googlebot-news", "googlebot-news"),
          Map.entry("googlebot-video", "googlebot-video"),
          Map.entry("googlebot", "googlebot"),
          Map.entry("bingbot", "bingbot"),
          Map.entry("adidxbot", "adidxbot"),
          Map.entry("yandexbot", "yandexbot"),
          Map.entry("baiduspider", "baiduspider"),
          Map.entry("baiduspider-render", "baiduspider"),
          Map.entry("duckduckbot", "duckduckbot"),
          Map.entry("duckduckbot-https", "duckduckbot"),
          Map.entry("applebot", "applebot"),
          Map.entry("applebot-extended", "applebot"),
          Map.entry("yahoo! slurp", "yahoo-slurp"),
          Map.entry("petalbot", "petalbot"),
          Map.entry("bytespider", "bytespider"),
          Map.entry("ahrefsbot", "ahrefsbot"),
          Map.entry("semrushbot", "semrushbot"),
          Map.entry("semrushbot-ba", "semrushbot"),
          Map.entry("semrushbot-si", "semrushbot"),
          Map.entry("mj12bot", "mj12bot"),
          Map.entry("dotbot/", "dotbot"),
          Map.entry("ccbot/", "ccbot"),
          Map.entry("gptbot", "gptbot"),
          Map.entry("oai-searchbot", "oai-searchbot"),
          Map.entry("chatgpt-user", "chatgpt-user"),
          Map.entry("claudebot", "claudebot"),
          Map.entry("perplexitybot", "perplexitybot"),
          Map.entry("amazonbot", "amazonbot"),
          Map.entry("facebookexternalhit", "facebookexternalhit"),
          Map.entry("meta-externalagent", "meta-externalagent"),
          Map.entry("twitterbot", "twitterbot"),
          Map.entry("telegrambot", "telegrambot"),
          Map.entry("discordbot", "discordbot"),
          Map.entry("slackbot", "slackbot"),
          Map.entry("slackbot-linkexpanding", "slackbot"),
          Map.entry("slackbot-imgproxy", "slackbot"),
          Map.entry("linkedinbot", "linkedinbot"),
          Map.entry("pinterestbot", "pinterestbot"),
          Map.entry("redditbot", "redditbot"),
          Map.entry("seznambot", "seznambot"),
          Map.entry("dataforseobot", "dataforseobot"),
          Map.entry("mojeekbot", "mojeekbot"),
          Map.entry("ahrefssiteaudit", "ahrefssiteaudit"),
          Map.entry("barkrowler", "barkrowler"),
          Map.entry("serpstatbot", "serpstatbot"),
          Map.entry("zoominfobot", "zoominfobot"),
          Map.entry("screaming frog seo spider", "screaming-frog"),
          Map.entry("sogou web spider", "sogou-spider"),
          Map.entry("sogou inst spider", "sogou-spider"),
          Map.entry("sogou pic spider", "sogou-spider"),
          Map.entry("sogou news spider", "sogou-spider"),
          Map.entry("sogou orion spider", "sogou-spider"),
          Map.entry("yandexmetrika", "yandexbot"),
          Map.entry("yandexmobilebot", "yandexbot"),
          Map.entry("yandeximages", "yandexbot"),
          Map.entry("mail.ru_bot", "mailru-bot"),
          Map.entry("vkshare", "vkshare"));

  private static final Map<String, String> TOOL_NAMES =
      Map.ofEntries(
          Map.entry("curl/", "curl"),
          Map.entry("libcurl/", "curl"),
          Map.entry("wget/", "wget"),
          Map.entry("python-requests/", "python-requests"),
          Map.entry("python-urllib/", "python-requests"),
          Map.entry("python-urllib3/", "python-requests"),
          Map.entry("python/", "python-requests"),
          Map.entry("aiohttp/", "python-requests"),
          Map.entry("go-http-client/", "go-http"),
          Map.entry("okhttp/", "java-http"),
          Map.entry("apache-httpclient/", "java-http"),
          Map.entry("httpie/", "httpie"),
          Map.entry("axios/", "node-http"),
          Map.entry("node-fetch/", "node-http"),
          Map.entry("undici", "node-http"),
          Map.entry("scrapy/", "scrapy"));

  private static final Map<String, String> ANCHORED_TOOLS = Map.of("java/", "java-http");

  private static final List<String> PREFILTER =
      List.of(
          "bot",
          "spider",
          "slurp",
          "inspectiontool",
          "chatgpt-user",
          "externalhit",
          "externalagent",
          "ahrefssiteaudit",
          "barkrowler",
          "yandex",
          "vkshare");

  private static final Set<String> FAMILIES =
      Stream.of(TOKENS.values(), TOOL_NAMES.values(), ANCHORED_TOOLS.values())
          .flatMap(Collection::stream)
          .collect(Collectors.toUnmodifiableSet());

  private CrawlerRegistry() {}

  public static String match(String lowerCaseUserAgent) {
    if (lowerCaseUserAgent == null || lowerCaseUserAgent.isEmpty()) return "";
    for (Map.Entry<String, String> tool : ANCHORED_TOOLS.entrySet()) {
      if (lowerCaseUserAgent.startsWith(tool.getKey())) return tool.getValue();
    }
    String tool = NameMatch.firstBounded(lowerCaseUserAgent, TOOL_NAMES);
    if (!tool.isEmpty()) return tool;
    if (!prefilter(lowerCaseUserAgent)) return "";
    return NameMatch.firstBounded(lowerCaseUserAgent, TOKENS);
  }

  public static boolean isKnownAutomation(String family) {
    return family != null && FAMILIES.contains(family);
  }

  private static boolean prefilter(String lowerCaseUserAgent) {
    for (String needle : PREFILTER) {
      if (lowerCaseUserAgent.contains(needle)) return true;
    }
    return false;
  }
}
