package org.studentdiscounts.antifraud.risk;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.studentdiscounts.antifraud.risk.RiskModel.Assessment;
import org.studentdiscounts.antifraud.risk.RiskModel.AuthorBotScore;
import org.studentdiscounts.antifraud.risk.RiskModel.AuthorHistory;
import org.studentdiscounts.antifraud.risk.RiskModel.Availability;
import org.studentdiscounts.antifraud.risk.RiskModel.Band;
import org.studentdiscounts.antifraud.risk.RiskModel.DuplicateCandidate;
import org.studentdiscounts.antifraud.risk.RiskModel.DuplicateCheck;
import org.studentdiscounts.antifraud.risk.RiskModel.Factor;
import org.studentdiscounts.antifraud.risk.RiskModel.FactorResult;
import org.studentdiscounts.antifraud.risk.RiskModel.TriggeredRule;
import org.studentdiscounts.antifraud.risk.SubmissionVersion.Attachment;
import org.studentdiscounts.antifraud.risk.SubmissionVersion.Offer;
import org.studentdiscounts.antifraud.risk.SubmissionVersion.Source;

public class RiskRules {
  static final int RECENT_REJECTIONS_DAYS = 90;
  private static final Set<String> VALUE_REQUIRED =
      Set.of("PERCENT", "FIXED_AMOUNT", "SPECIAL_PRICE");
  private static final Set<String> LINK_EXPECTED = Set.of("WEBSITE", "SOCIAL_MEDIA");
  private static final Set<String> SHORTENERS =
      Set.of(
          "bit.ly",
          "clck.ru",
          "tinyurl.com",
          "t.ly",
          "goo.su",
          "cutt.ly",
          "is.gd",
          "vk.cc",
          "u.to",
          "rebrand.ly",
          "ow.ly",
          "shorturl.at");
  private static final Pattern CONTACT =
      Pattern.compile(
          "(https?://|www\\.|t\\.me/|wa\\.me/|@[A-Za-z0-9_]{4,})", Pattern.CASE_INSENSITIVE);
  private static final Pattern PHONE_LIKE = Pattern.compile("\\+?\\d[\\d\\s()\\-]{8,}\\d");
  private final String rulesVersion;
  private final Clock clock;
  private final java.time.ZoneId zone;

  public RiskRules(String rulesVersion, java.time.ZoneId zone, Clock clock) {
    this.rulesVersion = rulesVersion;
    this.zone = zone;
    this.clock = clock;
  }

  public Assessment assess(
      SubmissionVersion version,
      AuthorHistory history,
      DuplicateCheck duplicates,
      AuthorBotScore botScore) {
    LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
    List<FactorResult> factors =
        List.of(
            duplicates(version, duplicates),
            perOffer(Factor.CONDITIONS, version, this::conditions),
            evidence(version),
            authorHistory(history),
            perOffer(Factor.ACTUALITY, version, (offer, index) -> actuality(offer, index, today)),
            behaviour(history, botScore));
    int score = Math.min(100, factors.stream().mapToInt(FactorResult::contribution).sum());
    boolean partial =
        factors.stream().anyMatch(factor -> factor.availability() != Availability.AVAILABLE);
    Instant now = clock.instant();
    return new Assessment(
        UUID.randomUUID(),
        version.submissionId(),
        version.versionId(),
        version.versionNo(),
        version.authorId(),
        score,
        Band.of(score),
        partial,
        rulesVersion,
        factors,
        now);
  }

  FactorResult duplicates(SubmissionVersion version, DuplicateCheck check) {
    if (check.availability() == Availability.UNAVAILABLE) {
      return result(Factor.DUPLICATES, Availability.UNAVAILABLE, List.of());
    }
    UUID ownPlace = version.payload().place() == null ? null : version.payload().place().id();
    TriggeredRule strongest = null;
    for (DuplicateCandidate candidate : check.candidates()) {
      if (Objects.equals(candidate.placeId(), ownPlace)) continue;
      TriggeredRule rule = duplicateRule(candidate);
      if (rule != null && (strongest == null || rule.points() > strongest.points())) {
        strongest = rule;
      }
    }
    return result(
        Factor.DUPLICATES,
        check.availability(),
        strongest == null ? List.of() : List.of(strongest));
  }

  private static TriggeredRule duplicateRule(DuplicateCandidate candidate) {
    Set<String> reasons = candidate.reasons();
    String code;
    int points;
    if (reasons.contains("SAME_ADDRESS")) {
      code = "SAME_ADDRESS";
      points = 25;
    } else if (reasons.contains("SIMILAR_NAME") && reasons.contains("NEARBY")) {
      code = "SIMILAR_NAME_NEARBY";
      points = 20;
    } else if (reasons.contains("SIMILAR_NAME")) {
      code = "SIMILAR_NAME";
      points = 12;
    } else if (reasons.contains("NEARBY")) {
      code = "NEARBY";
      points = 6;
    } else if (reasons.contains("SIMILAR_OFFER")) {
      code = "SIMILAR_OFFER";
      points = 0;
    } else {
      return null;
    }
    if (reasons.contains("SIMILAR_OFFER")) points += 5;
    return new TriggeredRule(
        code,
        points,
        null,
        "place " + candidate.placeId() + ", " + candidate.distanceMeters() + " m");
  }

  List<TriggeredRule> conditions(Offer offer, int index) {
    List<TriggeredRule> rules = new ArrayList<>();
    String type = offer.discountType() == null ? "" : offer.discountType();
    BigDecimal value = offer.discountValue();
    if ("PERCENT".equals(type) && value != null) {
      if (value.signum() <= 0 || value.compareTo(BigDecimal.valueOf(100)) > 0) {
        rules.add(new TriggeredRule("PERCENT_OUT_OF_RANGE", 20, index, value.toPlainString()));
      } else if (value.compareTo(BigDecimal.valueOf(80)) >= 0) {
        rules.add(new TriggeredRule("PERCENT_IMPLAUSIBLE", 10, index, value.toPlainString()));
      }
    }
    if (VALUE_REQUIRED.contains(type) && value == null) {
      rules.add(new TriggeredRule("VALUE_MISSING", 8, index, type));
    }
    String text = offer.conditions() == null ? "" : offer.conditions().strip();
    if (text.length() < 15) {
      rules.add(new TriggeredRule("CONDITIONS_TOO_SHORT", 6, index, text.length() + " chars"));
    }
    if (CONTACT.matcher(text).find() || phoneLike(text)) {
      rules.add(new TriggeredRule("CONTACTS_IN_CONDITIONS", 8, index, null));
    }
    if (shouting(text)) rules.add(new TriggeredRule("SHOUTING", 4, index, null));
    return rules;
  }

  FactorResult evidence(SubmissionVersion version) {
    List<Attachment> attachments = version.payload().attachments();
    List<Offer> offers = version.payload().offers();
    List<TriggeredRule> strongest = List.of();
    int strongestPoints = -1;
    for (int index = 0; index < offers.size(); index++) {
      List<TriggeredRule> rules = offerEvidence(offers.get(index), index, attachments);
      int points = rules.stream().mapToInt(TriggeredRule::points).sum();
      if (points > strongestPoints) {
        strongest = rules;
        strongestPoints = points;
      }
    }
    List<TriggeredRule> rules = new ArrayList<>(strongest);
    if (attachments.stream().noneMatch(attachment -> "PHOTO".equals(attachment.purpose()))) {
      rules.add(new TriggeredRule("NO_PHOTO", 4, null, null));
    }
    return result(Factor.EVIDENCE, Availability.AVAILABLE, rules);
  }

  private static List<TriggeredRule> offerEvidence(
      Offer offer, int index, List<Attachment> attachments) {
    List<TriggeredRule> rules = new ArrayList<>();
    Source source = offer.source();
    String url = source == null ? null : blankToNull(source.url());
    String note = source == null ? null : blankToNull(source.note());
    boolean proof =
        attachments.stream()
            .anyMatch(attachment ->
                "PROOF".equals(attachment.purpose())
                    && (attachment.offerIndex() == null || attachment.offerIndex() == index));
    if (url == null && note == null && !proof) {
      rules.add(new TriggeredRule("NO_SOURCE_OR_PROOF", 14, index, null));
    }
    if (source != null && LINK_EXPECTED.contains(source.type()) && url == null) {
      rules.add(new TriggeredRule("SOURCE_WITHOUT_LINK", 6, index, source.type()));
    }
    if (url != null) {
      URI uri = uri(url);
      String host =
          uri == null || uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
      if (host.startsWith("www.")) host = host.substring(4);
      if (SHORTENERS.contains(host)) rules.add(new TriggeredRule("LINK_SHORTENER", 8, index, host));
      if (uri != null && "http".equalsIgnoreCase(uri.getScheme())) {
        rules.add(new TriggeredRule("PLAIN_HTTP_LINK", 2, index, host));
      }
    }
    return rules;
  }

  List<TriggeredRule> actuality(Offer offer, int index, LocalDate today) {
    List<TriggeredRule> rules = new ArrayList<>();
    LocalDate from = offer.validFrom();
    LocalDate until = offer.validUntil();
    if (from != null && until != null && from.isAfter(until)) {
      rules.add(new TriggeredRule("INVERTED_PERIOD", 10, index, from + ".." + until));
    } else if (until != null && until.isBefore(today)) {
      rules.add(new TriggeredRule("ALREADY_EXPIRED", 10, index, until.toString()));
    } else if (until != null && !until.isAfter(today.plusDays(3))) {
      rules.add(new TriggeredRule("EXPIRES_SOON", 4, index, until.toString()));
    }
    if (from != null && from.isAfter(today.plusDays(180))) {
      rules.add(new TriggeredRule("STARTS_FAR_AHEAD", 4, index, from.toString()));
    }
    return rules;
  }

  FactorResult authorHistory(AuthorHistory history) {
    int rejected = history.rejectedRecently();
    if (rejected <= 0) return result(Factor.AUTHOR_HISTORY, Availability.AVAILABLE, List.of());
    int points = Math.min(3, rejected) * 5;
    return result(
        Factor.AUTHOR_HISTORY,
        Availability.AVAILABLE,
        List.of(
            new TriggeredRule(
                "REJECTED_BEFORE",
                points,
                null,
                rejected + " in " + RECENT_REJECTIONS_DAYS + " days")));
  }

  FactorResult behaviour(AuthorHistory history, AuthorBotScore botScore) {
    List<TriggeredRule> rules = new ArrayList<>();
    int burst = history.submissionsLastHour();
    if (burst >= 10) {
      rules.add(new TriggeredRule("SUBMISSION_BURST", 10, null, burst + " per hour"));
    } else if (burst >= 5) {
      rules.add(new TriggeredRule("SUBMISSION_BURST", 5, null, burst + " per hour"));
    }
    if (history.copiedFrom() > 0) {
      rules.add(
          new TriggeredRule("CONTENT_COPIED", 5, null, history.copiedFrom() + " other authors"));
    }
    if (botScore.confirmed()) {
      rules.add(new TriggeredRule("AUTHOR_AUTOMATION_CONFIRMED", 10, null, null));
    } else if (botScore.observed() && botScore.score() >= 50) {
      rules.add(new TriggeredRule("AUTHOR_BOT_SCORE", 5, null, String.valueOf(botScore.score())));
    }
    Availability availability =
        botScore.availability() == Availability.AVAILABLE
            ? Availability.AVAILABLE
            : Availability.PARTIAL;
    return result(Factor.BEHAVIOUR, availability, rules);
  }

  private interface OfferRule {
    List<TriggeredRule> apply(Offer offer, int index);
  }

  private static FactorResult perOffer(Factor factor, SubmissionVersion version, OfferRule rule) {
    List<TriggeredRule> strongest = List.of();
    int strongestPoints = 0;
    List<Offer> offers = version.payload().offers();
    for (int index = 0; index < offers.size(); index++) {
      List<TriggeredRule> rules = rule.apply(offers.get(index), index);
      int points = rules.stream().mapToInt(TriggeredRule::points).sum();
      if (points > strongestPoints) {
        strongest = rules;
        strongestPoints = points;
      }
    }
    return result(factor, Availability.AVAILABLE, strongest);
  }

  private static FactorResult result(
      Factor factor, Availability availability, List<TriggeredRule> rules) {
    int points = rules.stream().mapToInt(TriggeredRule::points).sum();
    return new FactorResult(
        factor,
        Math.min(factor.maxContribution(), points),
        factor.maxContribution(),
        availability,
        List.copyOf(rules));
  }

  private static boolean phoneLike(String text) {
    var matcher = PHONE_LIKE.matcher(text);
    while (matcher.find()) {
      String match = matcher.group();
      String digits = match.replaceAll("\\D", "");
      boolean international =
          match.startsWith("+") && digits.length() >= 11 && digits.length() <= 13;
      boolean domestic =
          digits.length() == 11 && (digits.charAt(0) == '7' || digits.charAt(0) == '8');
      if (international || domestic) return true;
    }
    return false;
  }

  private static boolean shouting(String text) {
    if (text.contains("!!!")) return true;
    long letters = text.codePoints().filter(Character::isLetter).count();
    if (letters < 12) return false;
    long upper = text.codePoints().filter(Character::isUpperCase).count();
    return upper * 10 > letters * 6;
  }

  private static URI uri(String url) {
    try {
      return URI.create(url);
    } catch (IllegalArgumentException malformed) {
      return null;
    }
  }

  private static String blankToNull(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
