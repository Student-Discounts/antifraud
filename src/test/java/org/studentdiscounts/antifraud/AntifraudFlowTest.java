package org.studentdiscounts.antifraud;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AntifraudFlowTest {
  static final String ISSUER = "http://auth.test";
  static final String CHROME =
      "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko)"
          + " Chrome/131.0.0.0 Safari/537.36";
  static final RSAKey SIGNING_KEY = rsaKey();
  static final AtomicReference<Response> CATALOG_RESPONSE =
      new AtomicReference<>(new Response(200, "{\"candidates\":[]}"));
  static final HttpServer STUBS = stubs();
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-bookworm");
  static final GenericContainer<?> VALKEY =
      new GenericContainer<>("valkey/valkey:9.2.2").withExposedPorts(6379);
  static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.0");

  record Response(int status, String body) {}

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    DATABASE.start();
    VALKEY.start();
    KAFKA.start();
    String stubs = "http://127.0.0.1:" + STUBS.getAddress().getPort();
    registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
    registry.add("spring.datasource.username", DATABASE::getUsername);
    registry.add("spring.datasource.password", DATABASE::getPassword);
    registry.add("spring.data.redis.host", VALKEY::getHost);
    registry.add("spring.data.redis.port", () -> VALKEY.getMappedPort(6379));
    registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> ISSUER);
    registry.add(
        "spring.security.oauth2.resourceserver.jwt.jwk-set-uri", () -> stubs + "/jwks.json");
    registry.add(
        "antifraud.bot-scoring.token-secret", () -> "integration-secret-at-least-32-bytes!");
    registry.add(
        "antifraud.bot-scoring.ip-hash-salt", () -> "integration-salt-at-least-32-bytes-ok");
    registry.add("antifraud.risk.catalog-base-url", () -> stubs);
    registry.add("antifraud.risk.local-topics-enabled", () -> "true");
    registry.add("antifraud.risk.outbox-delay", () -> "200ms");
  }

  @TestConfiguration
  static class Topics {
    @Bean
    NewTopic submissionEvents() {
      return TopicBuilder.name("submission.events.v1").partitions(1).replicas(1).build();
    }
  }

  @LocalServerPort int port;
  @Autowired KafkaTemplate<String, String> kafka;
  @Autowired NamedParameterJdbcTemplate jdbc;
  @Autowired ObjectMapper json;
  final HttpClient http = HttpClient.newHttpClient();

  @AfterAll
  static void stopStubs() {
    STUBS.stop(0);
  }

  @BeforeEach
  void neutralCatalog() {
    CATALOG_RESPONSE.set(new Response(200, "{\"candidates\":[]}"));
  }

  @Test
  void browserVisitorStaysCleanWhileScriptedClientIsConfirmed() throws Exception {
    UUID student = UUID.randomUUID();
    UUID scraper = UUID.randomUUID();
    String token = visitorToken();

    HttpResponse<String> human =
        post("/api/v1/antifraud/events", batch(token, 3, false, 0), browserHeaders(student));
    assertThat(human.statusCode()).isEqualTo(202);
    HttpResponse<String> script =
        post(
            "/api/v1/antifraud/events",
            batch(null, 1, false, 0),
            Map.of(
                "User-Agent",
                "python-requests/2.32.3",
                "Authorization",
                bearer(scraper, "STUDENT")));
    assertThat(script.statusCode()).isEqualTo(202);

    JsonNode clean = moderatorGet("/api/v1/antifraud/moderation/bot-scores/users/" + student);
    assertThat(clean.path("score").asInt()).isLessThan(30);
    assertThat(clean.path("band").asString()).isEqualTo("CLEAN");
    assertThat(clean.path("confirmed").asBoolean()).isFalse();
    assertThat(clean.path("activity").path("PAGE_VIEW").asInt()).isEqualTo(3);

    JsonNode bot = moderatorGet("/api/v1/antifraud/moderation/bot-scores/users/" + scraper);
    assertThat(bot.path("confirmed").asBoolean()).isTrue();
    assertThat(bot.path("score").asInt()).isGreaterThanOrEqualTo(90);
    assertThat(bot.path("reasons").has("KNOWN_AUTOMATION")).isTrue();
    assertThat(bot.path("reasons").has("TOKEN_MISSING")).isTrue();

    List<String> listed = new ArrayList<>();
    moderatorGet("/api/v1/antifraud/moderation/bot-scores?subjectType=USER&minScore=50&limit=100")
        .path("items")
        .forEach(item -> listed.add(item.path("subjectId").asString()));
    assertThat(listed).contains(scraper.toString()).doesNotContain(student.toString());
  }

  @Test
  void webdriverAndForgedTokensAreHardEvidenceAndVisitorKeepsIdentity() throws Exception {
    UUID driven = UUID.randomUUID();
    String token = visitorToken();
    post("/api/v1/antifraud/events", batch(token, 1, true, 0), browserHeaders(driven));
    JsonNode profile = moderatorGet("/api/v1/antifraud/moderation/bot-scores/users/" + driven);
    assertThat(profile.path("reasons").has("WEBDRIVER")).isTrue();
    assertThat(profile.path("confirmed").asBoolean()).isTrue();

    UUID forger = UUID.randomUUID();
    String forged = token.substring(0, token.lastIndexOf('.') + 1) + "AAAA";
    post("/api/v1/antifraud/events", batch(forged, 1, false, 0), browserHeaders(forger));
    assertThat(
            moderatorGet("/api/v1/antifraud/moderation/bot-scores/users/" + forger)
                .path("reasons")
                .has("TOKEN_FORGED"))
        .isTrue();

    JsonNode issued = json.readTree(token(json.writeValueAsString(Map.of("token", token))).body());
    String visitor = token.split("\\.")[1];
    assertThat(issued.path("visitorId").asString()).isEqualTo(visitor);
    assertThat(
            moderatorGet("/api/v1/antifraud/moderation/bot-scores/visitors/" + visitor)
                .path("events")
                .asInt())
        .isEqualTo(1);
  }

  @Test
  void sustainedBurstsTriggerVelocity() throws Exception {
    UUID clicker = UUID.randomUUID();
    String token = visitorToken();
    for (int i = 0; i < 4; i++) {
      post("/api/v1/antifraud/events", batch(token, 20, false, 0), browserHeaders(clicker));
    }
    JsonNode profile = moderatorGet("/api/v1/antifraud/moderation/bot-scores/users/" + clicker);
    assertThat(profile.path("reasons").path("HIGH_VELOCITY").asInt()).isEqualTo(1);
    assertThat(profile.path("lastScore").asInt()).isGreaterThanOrEqualTo(30);
    assertThat(profile.path("events").asInt()).isEqualTo(80);
  }

  @Test
  void hiddenTrapCountsOnlyTopLevelNavigationFromTheRealClientAddress() throws Exception {
    String trapped = "198.51.100." + (int) (Math.random() * 200 + 1);
    HttpResponse<String> embedded =
        get(
            "/api/v1/antifraud/trap",
            Map.of("X-Real-IP", trapped, "Sec-Fetch-Dest", "image", "Sec-Fetch-Mode", "no-cors"));
    assertThat(embedded.statusCode()).isEqualTo(204);
    UUID before = UUID.randomUUID();
    post(
        "/api/v1/antifraud/events",
        batch(visitorToken(), 1, false, 0),
        withRealIp(browserHeaders(before), trapped));
    assertThat(
            moderatorGet("/api/v1/antifraud/moderation/bot-scores/users/" + before)
                .path("reasons")
                .has("DECOY"))
        .isFalse();

    HttpResponse<String> navigation =
        get(
            "/api/v1/antifraud/trap",
            Map.of(
                "X-Real-IP", trapped, "Sec-Fetch-Dest", "document", "Sec-Fetch-Mode", "navigate"));
    assertThat(navigation.statusCode()).isEqualTo(204);
    assertThat(navigation.headers().firstValue("X-Robots-Tag")).hasValue("noindex, nofollow");
    UUID after = UUID.randomUUID();
    post(
        "/api/v1/antifraud/events",
        batch(visitorToken(), 1, false, 0),
        withRealIp(browserHeaders(after), trapped));
    JsonNode caught = moderatorGet("/api/v1/antifraud/moderation/bot-scores/users/" + after);
    assertThat(caught.path("reasons").has("DECOY")).isTrue();
    assertThat(caught.path("lastScore").asInt()).isEqualTo(25);
    assertThat(caught.path("reasons").has("IP_REPUTATION")).isFalse();
  }

  @Test
  void moderationEndpointsRequireReviewerRoleAndInputIsValidated() throws Exception {
    String path = "/api/v1/antifraud/moderation/bot-scores/users/" + UUID.randomUUID();
    HttpResponse<String> anonymous = get(path, Map.of());
    assertThat(anonymous.statusCode()).isEqualTo(401);
    assertThat(anonymous.headers().firstValue("Content-Type")).hasValue("application/problem+json");
    assertThat(json.readTree(anonymous.body()).path("code").asString()).isEqualTo("UNAUTHORIZED");
    assertThat(
            get(path, Map.of("Authorization", bearer(UUID.randomUUID(), "STUDENT"))).statusCode())
        .isEqualTo(403);
    HttpResponse<String> unknown =
        get(path, Map.of("Authorization", bearer(UUID.randomUUID(), "MODERATOR")));
    assertThat(unknown.statusCode()).isEqualTo(404);
    assertThat(json.readTree(unknown.body()).path("code").asString())
        .isEqualTo("SUBJECT_NOT_OBSERVED");

    assertThat(
            post("/api/v1/antifraud/events", batch(null, 21, false, 0), browserHeaders(null))
                .statusCode())
        .isEqualTo(400);
    assertThat(
            post(
                    "/api/v1/antifraud/events",
                    "{\"events\":[{\"type\":\"HACK\"}]}",
                    browserHeaders(null))
                .statusCode())
        .isEqualTo(400);
    HttpResponse<String> invalidToken =
        post(
            "/api/v1/antifraud/events",
            batch(null, 1, false, 0),
            Map.of("Authorization", "Bearer broken", "User-Agent", CHROME));
    assertThat(invalidToken.statusCode()).isEqualTo(202);
    assertThat(get("/internal/v1/bot-scores/users/" + UUID.randomUUID(), Map.of()).statusCode())
        .isEqualTo(404);
  }

  @Test
  void documentedSubmissionGetsLowRiskAssessmentAndEventIsPublished() throws Exception {
    UUID submission = UUID.randomUUID();
    UUID version = UUID.randomUUID();
    UUID eventId = UUID.randomUUID();
    String event =
        submitted(eventId, submission, version, UUID.randomUUID(), goodPayload(), "b".repeat(64));
    try (KafkaConsumer<String, String> consumer = assessmentsConsumer()) {
      kafka.send("submission.events.v1", submission.toString(), event).get();
      JsonNode assessment = awaitAssessment(submission);
      assertThat(assessment.path("versionId").asString()).isEqualTo(version.toString());
      assertThat(assessment.path("band").asString()).isEqualTo("LOW");
      assertThat(assessment.path("partial").asBoolean()).isFalse();
      assertThat(assessment.path("factors")).hasSize(6);
      assertThat(assessment.path("rulesVersion").asString()).isEqualTo("risk-rules-v1");

      JsonNode published = awaitPublished(consumer, submission);
      assertThat(published.path("eventType").asString()).isEqualTo("RiskAssessed");
      assertThat(published.path("producer").asString()).isEqualTo("antifraud");
      assertThat(published.path("correlationId").asString())
          .isEqualTo("corr-" + submission.toString().substring(0, 8));
      assertThat(published.path("data").path("score").asInt())
          .isEqualTo(assessment.path("score").asInt());
    }

    kafka.send("submission.events.v1", submission.toString(), event).get();
    kafka.send("submission.events.v1", submission.toString(), "{not json").get();
    UUID marker = UUID.randomUUID();
    kafka
        .send(
            "submission.events.v1",
            marker.toString(),
            submitted(
                UUID.randomUUID(),
                marker,
                UUID.randomUUID(),
                UUID.randomUUID(),
                goodPayload(),
                "c".repeat(64)))
        .get();
    awaitAssessment(marker);
    assertThat(count("SELECT count(*) FROM risk_assessments WHERE submission_id=:id", submission))
        .isEqualTo(1);
    assertThat(count("SELECT count(*) FROM risk_outbox WHERE event_key=:id", submission.toString()))
        .isEqualTo(1);
  }

  @Test
  void riskySubmissionFromRejectedAutomatedAuthorIsHighRisk() throws Exception {
    UUID author = UUID.randomUUID();
    post(
        "/api/v1/antifraud/events",
        batch(null, 1, false, 0),
        Map.of("User-Agent", "curl/8.7.1", "Authorization", bearer(author, "STUDENT")));
    for (int i = 0; i < 2; i++) {
      UUID earlier = UUID.randomUUID();
      kafka
          .send(
              "submission.events.v1",
              earlier.toString(),
              submitted(
                  UUID.randomUUID(),
                  earlier,
                  UUID.randomUUID(),
                  author,
                  goodPayload(),
                  "d".repeat(63) + i))
          .get();
      kafka
          .send(
              "submission.events.v1",
              earlier.toString(),
              statusChanged(earlier, "PENDING_REVIEW", "REJECTED"))
          .get();
    }
    UUID foreignPlace = UUID.randomUUID();
    CATALOG_RESPONSE.set(
        new Response(
            200,
            "{\"candidates\":[{\"placeId\":\""
                + foreignPlace
                + "\",\"distanceMeters\":4,\"reasons\":[\"SAME_ADDRESS\",\"NEARBY\"]}]}"));
    UUID submission = UUID.randomUUID();
    Map<String, Object> risky = goodPayload();
    Map<String, Object> offer = new LinkedHashMap<>(firstOffer(risky));
    offer.put("conditions", "СКИДКА 95!!! пишите в t.me/promo");
    offer.put("discountValue", 95);
    offer.remove("source");
    offer.put("validUntil", LocalDate.now().minusDays(2).toString());
    risky.put("offers", List.of(offer));
    risky.put("attachments", List.of());
    kafka
        .send(
            "submission.events.v1",
            submission.toString(),
            submitted(
                UUID.randomUUID(), submission, UUID.randomUUID(), author, risky, "e".repeat(64)))
        .get();

    JsonNode assessment = awaitAssessment(submission);
    assertThat(assessment.path("band").asString()).isEqualTo("HIGH");
    Map<String, Integer> contributions = new LinkedHashMap<>();
    assessment
        .path("factors")
        .forEach(factor ->
            contributions.put(
                factor.path("factor").asString(), factor.path("contribution").asInt()));
    assertThat(contributions)
        .containsEntry("DUPLICATES", 25)
        .containsEntry("AUTHOR_HISTORY", 10)
        .containsEntry("BEHAVIOUR", 10)
        .containsEntry("ACTUALITY", 10)
        .containsEntry("CONDITIONS", 20)
        .containsEntry("EVIDENCE", 18);
    assertThat(assessment.path("score").asInt()).isEqualTo(93);
  }

  @Test
  void catalogOutageMakesAssessmentPartialInsteadOfPretendingThereAreNoDuplicates()
      throws Exception {
    CATALOG_RESPONSE.set(new Response(503, "{}"));
    UUID submission = UUID.randomUUID();
    kafka
        .send(
            "submission.events.v1",
            submission.toString(),
            submitted(
                UUID.randomUUID(),
                submission,
                UUID.randomUUID(),
                UUID.randomUUID(),
                goodPayload(),
                "f".repeat(64)))
        .get();
    JsonNode assessment = awaitAssessment(submission);
    assertThat(assessment.path("partial").asBoolean()).isTrue();
    assertThat(assessment.path("factors").get(0).path("availability").asString())
        .isEqualTo("UNAVAILABLE");
    assertThat(
            get(
                    "/api/v1/antifraud/moderation/assessments/" + UUID.randomUUID(),
                    Map.of("Authorization", bearer(UUID.randomUUID(), "SENIOR_MODERATOR")))
                .statusCode())
        .isEqualTo(404);
  }

  private JsonNode awaitAssessment(UUID submission) {
    AtomicReference<JsonNode> found = new AtomicReference<>();
    await()
        .atMost(Duration.ofSeconds(60))
        .pollInterval(Duration.ofMillis(200))
        .until(() -> {
          HttpResponse<String> response =
              get(
                  "/api/v1/antifraud/moderation/assessments/" + submission,
                  Map.of("Authorization", bearer(UUID.randomUUID(), "MODERATOR")));
          if (response.statusCode() != 200) return false;
          found.set(json.readTree(response.body()));
          return true;
        });
    return found.get();
  }

  private JsonNode awaitPublished(KafkaConsumer<String, String> consumer, UUID submission) {
    AtomicReference<JsonNode> found = new AtomicReference<>();
    await()
        .atMost(Duration.ofSeconds(30))
        .until(() -> {
          for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(300))) {
            if (record.key().equals(submission.toString()))
              found.set(json.readTree(record.value()));
          }
          return found.get() != null;
        });
    return found.get();
  }

  private KafkaConsumer<String, String> assessmentsConsumer() {
    Properties properties = new Properties();
    properties.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
    properties.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
    properties.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    KafkaConsumer<String, String> consumer =
        new KafkaConsumer<>(properties, new StringDeserializer(), new StringDeserializer());
    consumer.subscribe(List.of("risk.events.v1"));
    return consumer;
  }

  private long count(String sql, Object id) {
    Long value = jdbc.queryForObject(sql, new MapSqlParameterSource("id", id), Long.class);
    return value == null ? 0 : value;
  }

  private String visitorToken() throws Exception {
    HttpResponse<String> response = token("{}");
    assertThat(response.statusCode()).isEqualTo(200);
    return json.readTree(response.body()).path("token").asString();
  }

  private HttpResponse<String> token(String body) throws Exception {
    return post("/api/v1/antifraud/visitor-tokens", body, Map.of("User-Agent", CHROME));
  }

  private String batch(String token, int events, boolean webdriver, int automationScore) {
    Map<String, Object> body = new LinkedHashMap<>();
    if (token != null) body.put("token", token);
    List<Map<String, Object>> items = new ArrayList<>();
    for (int i = 0; i < events; i++) items.add(Map.of("type", "PAGE_VIEW"));
    body.put("events", items);
    body.put(
        "client",
        Map.of(
            "webdriver",
            webdriver,
            "driverArtifact",
            false,
            "automationScore",
            automationScore,
            "fingerprint",
            "0a1b2c3d"));
    return json.writeValueAsString(body);
  }

  private static Map<String, String> browserHeaders(UUID user) {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("User-Agent", CHROME);
    headers.put("Accept-Language", "ru-RU,ru;q=0.9");
    headers.put("Accept-Encoding", "gzip, deflate, br");
    if (user != null) headers.put("Authorization", bearer(user, "STUDENT"));
    return headers;
  }

  private static Map<String, String> withRealIp(Map<String, String> headers, String ip) {
    Map<String, String> copy = new LinkedHashMap<>(headers);
    copy.put("X-Real-IP", ip);
    return copy;
  }

  private JsonNode moderatorGet(String path) throws Exception {
    HttpResponse<String> response =
        get(path, Map.of("Authorization", bearer(UUID.randomUUID(), "MODERATOR")));
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return json.readTree(response.body());
  }

  private HttpResponse<String> get(String path, Map<String, String> headers) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).GET();
    headers.forEach(request::header);
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String path, String body, Map<String, String> headers)
      throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    headers.forEach(request::header);
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private String submitted(
      UUID eventId,
      UUID submission,
      UUID version,
      UUID author,
      Map<String, Object> payload,
      String sha) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("submissionId", submission);
    data.put("versionId", version);
    data.put("versionNo", 1);
    data.put("payload", payload);
    data.put("payloadSchemaVersion", 1);
    data.put("contentSha256", sha);
    data.put("baseOfferRowVersion", null);
    data.put("authorId", author);
    data.put("rowVersion", 1);
    return envelope(eventId, "SubmissionSubmitted", submission, data);
  }

  private String statusChanged(UUID submission, String from, String to) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("submissionId", submission);
    data.put("fromStatus", from);
    data.put("toStatus", to);
    data.put("rowVersion", 3);
    data.put("actorId", UUID.randomUUID());
    data.put("reason", "Не подтверждено");
    return envelope(UUID.randomUUID(), "SubmissionStatusChanged", submission, data);
  }

  private String envelope(UUID eventId, String type, UUID submission, Map<String, Object> data) {
    Map<String, Object> event = new LinkedHashMap<>();
    event.put("eventId", eventId);
    event.put("eventType", type);
    event.put("schemaVersion", 1);
    event.put("producer", "submission");
    event.put("occurredAt", Instant.now().toString());
    event.put("correlationId", "corr-" + submission.toString().substring(0, 8));
    event.put("data", data);
    event.put("aggregateSequence", 1);
    return json.writeValueAsString(event);
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> firstOffer(Map<String, Object> payload) {
    return ((List<Map<String, Object>>) payload.get("offers")).getFirst();
  }

  private static Map<String, Object> goodPayload() {
    Map<String, Object> place = new LinkedHashMap<>();
    place.put("id", null);
    place.put("name", "Кофейня Зерно");
    place.put("city", "Санкт-Петербург");
    place.put("addressLine", "Кронверкский пр., 49");
    place.put("categoryCode", "cafe");
    place.put("location", Map.of("lat", 59.957, "lon", 30.308));
    Map<String, Object> offer = new LinkedHashMap<>();
    offer.put("id", null);
    offer.put("conditions", "Скидка 15% на напитки по студенческому билету");
    offer.put("discountType", "PERCENT");
    offer.put("discountValue", 15);
    offer.put("source", Map.of("type", "WEBSITE", "url", "https://coffee.example.org/students"));
    offer.put("validFrom", LocalDate.now().minusDays(5).toString());
    offer.put("validUntil", LocalDate.now().plusDays(90).toString());
    offer.put("schedule", List.of());
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("place", place);
    payload.put("offers", List.of(offer));
    payload.put(
        "attachments",
        List.of(
            Map.of("mediaAssetId", UUID.randomUUID().toString(), "purpose", "PHOTO"),
            Map.of(
                "mediaAssetId",
                UUID.randomUUID().toString(),
                "purpose",
                "PROOF",
                "offerIndex",
                0)));
    return payload;
  }

  static String bearer(UUID subject, String role) {
    try {
      JWTClaimsSet claims =
          new JWTClaimsSet.Builder()
              .issuer(ISSUER)
              .audience("student-discounts-api")
              .subject(subject.toString())
              .claim("roles", List.of(role))
              .claim("sid", UUID.randomUUID().toString())
              .issueTime(new Date())
              .expirationTime(Date.from(Instant.now().plusSeconds(600)))
              .build();
      SignedJWT jwt =
          new SignedJWT(
              new JWSHeader.Builder(JWSAlgorithm.RS256)
                  .keyID(SIGNING_KEY.getKeyID())
                  .type(JOSEObjectType.JWT)
                  .build(),
              claims);
      jwt.sign(new RSASSASigner(SIGNING_KEY));
      return "Bearer " + jwt.serialize();
    } catch (Exception failure) {
      throw new IllegalStateException(failure);
    }
  }

  private static RSAKey rsaKey() {
    try {
      return new RSAKeyGenerator(2048).keyID("test").generate();
    } catch (Exception failure) {
      throw new IllegalStateException(failure);
    }
  }

  private static HttpServer stubs() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/jwks.json",
          exchange -> respond(exchange, 200, new JWKSet(SIGNING_KEY.toPublicJWK()).toString()));
      server.createContext(
          "/api/v1/catalog/places/duplicates",
          exchange -> {
            Response response = CATALOG_RESPONSE.get();
            respond(exchange, response.status(), response.body());
          });
      server.start();
      return server;
    } catch (IOException failure) {
      throw new IllegalStateException(failure);
    }
  }

  private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
      throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json");
    exchange.sendResponseHeaders(status, bytes.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }
}
