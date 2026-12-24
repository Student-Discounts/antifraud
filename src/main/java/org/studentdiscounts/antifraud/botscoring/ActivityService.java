package org.studentdiscounts.antifraud.botscoring;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

public class ActivityService {
  private static final Logger LOG = LoggerFactory.getLogger(ActivityService.class);
  private final TransportInspector inspector;
  private final VisitorTokens tokens;
  private final BotScorer scorer;
  private final ActivityStore store;
  private final BotScoringProperties properties;
  private final MeterRegistry meters;
  private final Clock clock;

  public ActivityService(
      TransportInspector inspector,
      VisitorTokens tokens,
      BotScorer scorer,
      ActivityStore store,
      BotScoringProperties properties,
      MeterRegistry meters,
      Clock clock) {
    this.inspector = inspector;
    this.tokens = tokens;
    this.scorer = scorer;
    this.store = store;
    this.properties = properties;
    this.meters = meters;
    this.clock = clock;
  }

  public record Activity(
      String token, List<ActivityType> events, ClientSignals client, Optional<UUID> userId) {}

  public Optional<BotScorer.Verdict> record(HttpServletRequest request, Activity activity) {
    Instant now = clock.instant();
    TransportSignals transport = inspector.inspect(request);
    VisitorTokens.Verified token = tokens.verify(activity.token());
    int events = activity.events().size();
    Optional<String> visitor =
        token.identifiesVisitor() ? Optional.of(token.visitorId().toString()) : Optional.empty();
    try {
      long velocity = store.velocity(identity(activity.userId(), visitor, transport), events);
      IpWindow window =
          transport.ipHash().isEmpty()
              ? IpWindow.EMPTY
              : store.recordIp(
                  transport.ipHash(),
                  visitor.orElse(""),
                  events,
                  transport.knownAutomation(),
                  transport.headerConsistency(),
                  now);
      boolean decoy = !transport.ipHash().isEmpty() && store.caughtByDecoy(transport.ipHash());
      BotScorer.Verdict verdict =
          scorer.score(
              new BotScorer.Observation(
                  transport,
                  activity.client(),
                  token.state(),
                  velocity,
                  IpReputation.of(window, properties.reputation()),
                  decoy));
      Map<ActivityType, Integer> kinds = new EnumMap<>(ActivityType.class);
      activity.events().forEach(kind -> kinds.merge(kind, 1, Integer::sum));
      visitor.ifPresent(
          id -> store.updateProfile(SubjectType.VISITOR, id, verdict, events, kinds, now));
      activity
          .userId()
          .ifPresent(id ->
              store.updateProfile(SubjectType.USER, id.toString(), verdict, events, kinds, now));
      count(verdict, events);
      return Optional.of(verdict);
    } catch (DataAccessException unavailable) {
      meters.counter("antifraud.bot.store.errors").increment();
      LOG.warn("Activity was not scored: store unavailable ({})", unavailable.getClass().getName());
      return Optional.empty();
    }
  }

  public boolean recordDecoy(HttpServletRequest request) {
    String ipHash = inspector.clientIpHash(request);
    if (ipHash.isEmpty()) return false;
    try {
      store.markDecoy(ipHash, clock.instant());
      meters.counter("antifraud.bot.decoy.hits").increment();
      return true;
    } catch (DataAccessException unavailable) {
      meters.counter("antifraud.bot.store.errors").increment();
      return false;
    }
  }

  private void count(BotScorer.Verdict verdict, int events) {
    meters.counter("antifraud.bot.events", "band", verdict.band().name()).increment(events);
    verdict
        .reasons()
        .forEach(
            reason -> meters.counter("antifraud.bot.reasons", "reason", reason.name()).increment());
    meters.summary("antifraud.bot.score").record(verdict.score());
  }

  private static String identity(
      Optional<UUID> user, Optional<String> visitor, TransportSignals transport) {
    if (user.isPresent()) return "u:" + user.get();
    if (visitor.isPresent()) return "v:" + visitor.get();
    return "i:" + transport.ipHash();
  }
}
