package org.studentdiscounts.antifraud.risk;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.backoff.ExponentialBackOff;
import org.studentdiscounts.antifraud.botscoring.ActivityStore;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "antifraud.risk.enabled", matchIfMissing = true)
public class RiskConfiguration {
  @Bean
  RiskStore riskStore(NamedParameterJdbcTemplate jdbc, ObjectMapper json) {
    return new RiskStore(jdbc, json);
  }

  @Bean
  RiskRules riskRules(RiskProperties properties, Clock clock) {
    return new RiskRules(properties.rulesVersion(), properties.zone(), clock);
  }

  @Bean
  DuplicateProbe duplicateProbe(RiskProperties properties) {
    return new DuplicateProbe(
        HttpClients.restClient(properties.catalogBaseUrl(), properties.httpTimeout()));
  }

  @Bean
  AuthorBehaviour authorBehaviour(RiskProperties properties, ObjectProvider<ActivityStore> local) {
    String remote = properties.botScoringBaseUrl();
    if (remote != null && !remote.isBlank()) {
      return new RemoteAuthorBehaviour(HttpClients.restClient(remote, properties.httpTimeout()));
    }
    ActivityStore store = local.getIfAvailable();
    if (store != null) return new LocalAuthorBehaviour(store);
    return authorId -> RiskModel.AuthorBotScore.unavailable();
  }

  @Bean
  RiskAssessor riskAssessor(
      RiskStore store,
      RiskRules rules,
      DuplicateProbe duplicates,
      AuthorBehaviour behaviour,
      TransactionTemplate transactions,
      ObjectMapper json,
      MeterRegistry meters,
      Clock clock) {
    return new RiskAssessor(store, rules, duplicates, behaviour, transactions, json, meters, clock);
  }

  @Bean
  SubmissionEventsListener submissionEventsListener(RiskAssessor assessor) {
    return new SubmissionEventsListener(assessor);
  }

  @Bean
  RiskOutboxRelay riskOutboxRelay(
      RiskStore store,
      KafkaTemplate<String, String> kafka,
      TransactionTemplate transactions,
      RiskProperties properties,
      Clock clock,
      MeterRegistry meters) {
    Gauge.builder("antifraud.risk.outbox.pending", store, RiskStore::pendingCount).register(meters);
    return new RiskOutboxRelay(store, kafka, transactions, properties, clock);
  }

  @Bean
  CommonErrorHandler retryingErrorHandler() {
    ExponentialBackOff backOff = new ExponentialBackOff(1000, 2.0);
    backOff.setMaxInterval(30_000);
    return new DefaultErrorHandler(backOff);
  }

  @Bean
  @ConditionalOnBooleanProperty("antifraud.risk.local-topics-enabled")
  NewTopic riskAssessmentsTopic(RiskProperties properties) {
    return TopicBuilder.name(properties.assessmentsTopic()).partitions(3).replicas(1).build();
  }
}
