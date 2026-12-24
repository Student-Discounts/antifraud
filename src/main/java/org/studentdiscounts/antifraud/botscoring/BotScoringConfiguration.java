package org.studentdiscounts.antifraud.botscoring;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;

@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "antifraud.bot-scoring.enabled", matchIfMissing = true)
public class BotScoringConfiguration {
  @Bean
  TransportInspector transportInspector(BotScoringProperties properties) {
    return new TransportInspector(properties);
  }

  @Bean
  VisitorTokens visitorTokens(BotScoringProperties properties, Clock clock) {
    return new VisitorTokens(properties, clock);
  }

  @Bean
  BotScorer botScorer(BotScoringProperties properties) {
    return new BotScorer(properties);
  }

  @Bean
  ActivityStore activityStore(StringRedisTemplate redis, BotScoringProperties properties) {
    return new ActivityStore(redis, properties);
  }

  @Bean
  SubjectResolver subjectResolver(ObjectProvider<JwtDecoder> decoder) {
    return new SubjectResolver(decoder);
  }

  @Bean
  ActivityService activityService(
      TransportInspector inspector,
      VisitorTokens tokens,
      BotScorer scorer,
      ActivityStore store,
      BotScoringProperties properties,
      MeterRegistry meters,
      Clock clock) {
    return new ActivityService(inspector, tokens, scorer, store, properties, meters, clock);
  }
}
