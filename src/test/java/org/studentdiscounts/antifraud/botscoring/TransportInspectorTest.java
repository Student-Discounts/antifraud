package org.studentdiscounts.antifraud.botscoring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class TransportInspectorTest {
  private static final String CHROME =
      "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko)"
          + " Chrome/131.0.0.0 Safari/537.36";
  private final TransportInspector inspector = new TransportInspector(TestProperties.botScoring());

  @Test
  void ordinaryBrowserWithFullHeadersLooksConsistent() {
    TransportSignals signals = inspector.inspect(browser(CHROME));
    assertThat(signals.userAgentFamily()).isEqualTo("chrome");
    assertThat(signals.knownAutomation()).isFalse();
    assertThat(signals.headless()).isFalse();
    assertThat(signals.headerConsistency()).isEqualTo(100);
    assertThat(signals.ipHash()).hasSize(64);
  }

  @Test
  void crawlersScriptsAndHeadlessBrowsersAreRecognised() {
    assertThat(family("Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)"))
        .isEqualTo("googlebot");
    assertThat(family("Mozilla/5.0 (compatible; YandexBot/3.0; +http://yandex.com/bots)"))
        .isEqualTo("yandexbot");
    assertThat(family("curl/8.7.1")).isEqualTo("curl");
    assertThat(family("python-requests/2.32.3")).isEqualTo("python-requests");
    assertThat(family("Java/21.0.2")).isEqualTo("java-http");
    assertThat(family("Mozilla/5.0 (X11; Linux x86_64) HeadlessChrome/131.0.0.0 Safari/537.36"))
        .isEqualTo("headless");
    assertThat(family("Mozilla/5.0 (compatible; SomeNewBot/1.0)")).isEqualTo("bot");
    assertThat(
            inspector
                .inspect(browser("Mozilla/5.0 (compatible; SomeNewBot/1.0)"))
                .knownAutomation())
        .isTrue();
    assertThat(family("Mozilla/5.0 (Windows NT 10.0) Chrome/120 YaBrowser/24.1 Safari/537.36"))
        .isEqualTo("yandex-browser");
    assertThat(family("Mozilla/5.0 (iPhone) AppleWebKit/605.1.15 Version/17.0 Safari/604.1"))
        .isEqualTo("safari");
  }

  @Test
  void missingBrowserHeadersLowerConsistency() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("User-Agent", "curl/8.7.1");
    request.addHeader("Accept", "*/*");
    assertThat(inspector.inspect(request).headerConsistency()).isEqualTo(50);
    assertThat(inspector.inspect(new MockHttpServletRequest()).headerConsistency()).isZero();
  }

  @Test
  void realIpIsTrustedOnlyFromConfiguredProxies() {
    MockHttpServletRequest viaGateway = browser(CHROME);
    viaGateway.setRemoteAddr("10.1.2.3");
    viaGateway.addHeader("X-Real-IP", "203.0.113.7");
    MockHttpServletRequest direct = browser(CHROME);
    direct.setRemoteAddr("203.0.113.7");
    MockHttpServletRequest spoofed = browser(CHROME);
    spoofed.setRemoteAddr("198.51.100.9");
    spoofed.addHeader("X-Real-IP", "203.0.113.7");
    MockHttpServletRequest garbage = browser(CHROME);
    garbage.setRemoteAddr("10.1.2.3");
    garbage.addHeader("X-Real-IP", "evil.example.org");

    String client = inspector.inspect(direct).ipHash();
    assertThat(inspector.inspect(viaGateway).ipHash()).isEqualTo(client);
    assertThat(inspector.inspect(spoofed).ipHash()).isNotEqualTo(client);
    assertThat(inspector.inspect(garbage).ipHash())
        .isEqualTo(inspector.inspect(remote("10.1.2.3")).ipHash());
  }

  @Test
  void networksMatchByPrefixForBothAddressFamilies() {
    ClientAddress addresses = new ClientAddress(List.of("172.16.0.0/12", "fd00::/8"));
    assertThat(addresses.trusted(ClientAddress.literal("172.31.255.1"))).isTrue();
    assertThat(addresses.trusted(ClientAddress.literal("172.32.0.1"))).isFalse();
    assertThat(addresses.trusted(ClientAddress.literal("fd12:3456::1"))).isTrue();
    assertThat(addresses.trusted(ClientAddress.literal("2001:db8::1"))).isFalse();
    assertThatThrownBy(() -> new ClientAddress(List.of("10.0.0.0/40")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private String family(String userAgent) {
    return inspector.inspect(browser(userAgent)).userAgentFamily();
  }

  private static MockHttpServletRequest remote(String address) {
    MockHttpServletRequest request = browser(CHROME);
    request.setRemoteAddr(address);
    return request;
  }

  static MockHttpServletRequest browser(String userAgent) {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("User-Agent", userAgent);
    request.addHeader("Accept", "application/json");
    request.addHeader("Accept-Language", "ru-RU,ru;q=0.9");
    request.addHeader("Accept-Encoding", "gzip, deflate, br");
    return request;
  }
}
