package org.studentdiscounts.antifraud.risk;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;

public class RiskOutboxRelay {
  private static final Logger LOG = LoggerFactory.getLogger(RiskOutboxRelay.class);
  private final RiskStore store;
  private final KafkaTemplate<String, String> kafka;
  private final TransactionTemplate transactions;
  private final RiskProperties properties;
  private final Clock clock;

  public RiskOutboxRelay(
      RiskStore store,
      KafkaTemplate<String, String> kafka,
      TransactionTemplate transactions,
      RiskProperties properties,
      Clock clock) {
    this.store = store;
    this.kafka = kafka;
    this.transactions = transactions;
    this.properties = properties;
    this.clock = clock;
  }

  @Scheduled(fixedDelayString = "${antifraud.risk.outbox-delay:1s}")
  public void deliver() {
    try {
      transactions.executeWithoutResult(status -> {
        List<RiskStore.PendingEvent> pending = store.lockPending(properties.outboxBatchSize());
        if (pending.isEmpty()) return;
        List<CompletableFuture<?>> sent =
            pending.stream()
                .<CompletableFuture<?>>map(event ->
                    kafka.send(properties.assessmentsTopic(), event.key(), event.payload()))
                .toList();
        await(CompletableFuture.allOf(sent.toArray(CompletableFuture[]::new)));
        Instant now = clock.instant();
        pending.forEach(event -> store.markDelivered(event.id(), now));
      });
    } catch (RuntimeException failure) {
      LOG.warn("Risk events were not delivered, will retry: {}", failure.getMessage());
    }
  }

  private static void await(CompletableFuture<Void> delivery) {
    try {
      delivery.get(15, TimeUnit.SECONDS);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while delivering risk events", interrupted);
    } catch (ExecutionException | TimeoutException failure) {
      throw new IllegalStateException("Kafka did not acknowledge risk events", failure);
    }
  }
}
