package org.studentdiscounts.antifraud.botscoring;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

public class ActivityStore {
  private static final RedisScript<Long> VELOCITY =
      new DefaultRedisScript<>(
          """
          local count = redis.call('INCRBY', KEYS[1], ARGV[1])
          if count == tonumber(ARGV[1]) then redis.call('PEXPIRE', KEYS[1], ARGV[2]) end
          return count
          """,
          Long.class);

  @SuppressWarnings("rawtypes")
  private static final RedisScript<List> IP_WINDOW =
      new DefaultRedisScript<>(
          """
          local buckets = #KEYS / 2
          local ttl = tonumber(ARGV[5])
          redis.call('HINCRBY', KEYS[1], 'count', ARGV[2])
          redis.call('HINCRBY', KEYS[1], 'automation', ARGV[3])
          redis.call('HINCRBY', KEYS[1], 'header', ARGV[4])
          redis.call('EXPIRE', KEYS[1], ttl)
          if ARGV[1] ~= '' then
            redis.call('PFADD', KEYS[buckets + 1], ARGV[1])
            redis.call('EXPIRE', KEYS[buckets + 1], ttl)
          end
          local count, automation, header, decoy = 0, 0, 0, 0
          for i = 1, buckets do
            local values = redis.call('HMGET', KEYS[i], 'count', 'automation', 'header', 'decoy')
            count = count + (tonumber(values[1]) or 0)
            automation = automation + (tonumber(values[2]) or 0)
            header = header + (tonumber(values[3]) or 0)
            decoy = decoy + (tonumber(values[4]) or 0)
          end
          local visitors = {}
          for i = buckets + 1, #KEYS do table.insert(visitors, KEYS[i]) end
          return {count, redis.call('PFCOUNT', unpack(visitors)), automation, decoy, header}
          """,
          List.class);

  private static final RedisScript<Long> DECOY =
      new DefaultRedisScript<>(
          """
          redis.call('SET', KEYS[1], '1', 'EX', ARGV[1])
          redis.call('HINCRBY', KEYS[2], 'decoy', 1)
          redis.call('EXPIRE', KEYS[2], ARGV[2])
          return 1
          """,
          Long.class);

  private static final RedisScript<Long> PROFILE =
      new DefaultRedisScript<>(
          """
          local score = tonumber(ARGV[1])
          local previous = tonumber(redis.call('HGET', KEYS[1], 'score'))
          local smoothing = tonumber(ARGV[5])
          local smoothed = score
          if previous then smoothed = math.floor(previous * (1 - smoothing) + score * smoothing + 0.5) end
          local peak = math.max(tonumber(redis.call('HGET', KEYS[1], 'peak')) or 0, score)
          redis.call('HSET', KEYS[1], 'score', smoothed, 'peak', peak, 'last', score, 'seen', ARGV[3])
          redis.call('HSETNX', KEYS[1], 'first', ARGV[3])
          redis.call('HINCRBY', KEYS[1], 'events', ARGV[8])
          if ARGV[2] == '1' then redis.call('HSET', KEYS[1], 'confirmed', '1') end
          for i = 10, #ARGV, 2 do redis.call('HINCRBY', KEYS[1], ARGV[i], ARGV[i + 1]) end
          redis.call('EXPIRE', KEYS[1], ARGV[4])
          local rank = smoothed
          if redis.call('HGET', KEYS[1], 'confirmed') == '1' then rank = math.max(rank, tonumber(ARGV[9])) end
          redis.call('ZADD', KEYS[2], rank, ARGV[6])
          local size = redis.call('ZCARD', KEYS[2])
          local limit = tonumber(ARGV[7])
          if size > limit then redis.call('ZREMRANGEBYRANK', KEYS[2], 0, size - limit - 1) end
          return rank
          """,
          Long.class);

  private final StringRedisTemplate redis;
  private final BotScoringProperties properties;

  public ActivityStore(StringRedisTemplate redis, BotScoringProperties properties) {
    this.redis = redis;
    this.properties = properties;
  }

  public long velocity(String identity, int events) {
    Long count =
        redis.execute(
            VELOCITY,
            List.of("af:vel:" + identity),
            String.valueOf(events),
            String.valueOf(properties.velocity().window().toMillis()));
    return count == null ? 0 : count;
  }

  public IpWindow recordIp(
      String ipHash,
      String visitorKey,
      int events,
      boolean knownAutomation,
      int headerConsistency,
      Instant now) {
    List<String> keys = ipKeys(ipHash, now);
    List<?> values =
        redis.execute(
            IP_WINDOW,
            keys,
            visitorKey,
            String.valueOf(events),
            String.valueOf(knownAutomation ? events : 0),
            String.valueOf((long) headerConsistency * events),
            String.valueOf(bucketTtl().toSeconds()));
    if (values == null || values.size() < 5) return IpWindow.EMPTY;
    return new IpWindow(
        asLong(values.get(0)),
        asLong(values.get(1)),
        asLong(values.get(2)),
        asLong(values.get(3)),
        asLong(values.get(4)));
  }

  public void markDecoy(String ipHash, Instant now) {
    redis.execute(
        DECOY,
        List.of(decoyKey(ipHash), ipKeys(ipHash, now).getFirst()),
        String.valueOf(properties.decoyTtl().toSeconds()),
        String.valueOf(bucketTtl().toSeconds()));
  }

  public boolean caughtByDecoy(String ipHash) {
    return Boolean.TRUE.equals(redis.hasKey(decoyKey(ipHash)));
  }

  public void updateProfile(
      SubjectType type,
      String subjectId,
      BotScorer.Verdict verdict,
      int events,
      Map<ActivityType, Integer> activity,
      Instant now) {
    List<String> args = new ArrayList<>();
    args.add(String.valueOf(verdict.score()));
    args.add(verdict.confirmed() ? "1" : "0");
    args.add(String.valueOf(now.toEpochMilli()));
    args.add(String.valueOf(properties.profileTtl().toSeconds()));
    args.add(String.valueOf(properties.profileSmoothing()));
    args.add(subjectId);
    args.add(String.valueOf(properties.indexSize()));
    args.add(String.valueOf(events));
    args.add(String.valueOf(properties.weights().confirmedFloor()));
    verdict.reasons().stream()
        .sorted()
        .forEach(reason -> {
          args.add("r:" + reason.name());
          args.add("1");
        });
    activity.forEach((kind, count) -> {
      args.add("t:" + kind.name());
      args.add(String.valueOf(count));
    });
    redis.execute(
        PROFILE, List.of(profileKey(type, subjectId), indexKey(type)), args.toArray(Object[]::new));
  }

  public Optional<SubjectProfile> profile(SubjectType type, String subjectId) {
    Map<Object, Object> hash = redis.opsForHash().entries(profileKey(type, subjectId));
    if (hash.isEmpty()) return Optional.empty();
    Map<String, String> fields = new java.util.HashMap<>();
    hash.forEach((field, value) -> fields.put(field.toString(), value.toString()));
    return Optional.of(
        SubjectProfile.fromHash(type, subjectId, fields, properties.weights().confirmedFloor()));
  }

  public List<SubjectProfile> highestScores(SubjectType type, int minScore, int limit) {
    Set<String> ids =
        redis
            .opsForZSet()
            .reverseRangeByScore(indexKey(type), minScore, Double.POSITIVE_INFINITY, 0, limit);
    if (ids == null) return List.of();
    List<SubjectProfile> profiles = new ArrayList<>();
    for (String id : ids) {
      Optional<SubjectProfile> profile = profile(type, id);
      if (profile.isPresent()) {
        profiles.add(profile.get());
      } else {
        redis.opsForZSet().remove(indexKey(type), id);
      }
    }
    return profiles;
  }

  private List<String> ipKeys(String ipHash, Instant now) {
    BotScoringProperties.Reputation reputation = properties.reputation();
    long bucket = reputation.bucket().toMillis();
    long current = now.toEpochMilli() / bucket * bucket;
    int count = reputation.buckets();
    List<String> counters = new ArrayList<>(count * 2);
    List<String> visitors = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      long start = current - i * bucket;
      counters.add("af:ip:{" + ipHash + "}:c:" + start);
      visitors.add("af:ip:{" + ipHash + "}:v:" + start);
    }
    counters.addAll(visitors);
    return counters;
  }

  private Duration bucketTtl() {
    return properties.reputation().window().plus(properties.reputation().bucket().multipliedBy(2));
  }

  private static String decoyKey(String ipHash) {
    return "af:decoy:{" + ipHash + "}";
  }

  private static String profileKey(SubjectType type, String subjectId) {
    return "af:profile:" + type.key() + ":" + subjectId;
  }

  private static String indexKey(SubjectType type) {
    return "af:index:" + type.key();
  }

  private static long asLong(Object value) {
    return value instanceof Number number ? number.longValue() : 0L;
  }
}
