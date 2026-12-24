package org.studentdiscounts.antifraud.risk;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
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
import org.studentdiscounts.antifraud.risk.SubmissionVersion.Place;
import org.studentdiscounts.antifraud.risk.SubmissionVersion.Source;

class RiskRulesTest {
  static final Instant NOW = Instant.parse("2026-12-24T09:00:00Z");
  static final LocalDate TODAY = LocalDate.of(2026, 12, 24);
  private static final AuthorHistory NEW_AUTHOR = new AuthorHistory(0, 1, 0);
  private static final DuplicateCheck NO_DUPLICATES =
      new DuplicateCheck(Availability.AVAILABLE, List.of());
  private final RiskRules rules =
      new RiskRules(
          "risk-rules-v1", ZoneId.of("Europe/Moscow"), Clock.fixed(NOW, ZoneId.of("UTC")));

  @Test
  void wellDocumentedSubmissionIsLowRiskWithEveryFactorExplained() {
    Assessment assessment =
        rules.assess(
            version(null, List.of(goodOffer()), proofAndPhoto()),
            NEW_AUTHOR,
            NO_DUPLICATES,
            AuthorBotScore.unobserved());
    assertThat(assessment.score()).isZero();
    assertThat(assessment.band()).isEqualTo(Band.LOW);
    assertThat(assessment.partial()).isFalse();
    assertThat(assessment.rulesVersion()).isEqualTo("risk-rules-v1");
    assertThat(assessment.factors())
        .extracting(FactorResult::factor)
        .containsExactly(Factor.values());
    assertThat(assessment.factors().stream().mapToInt(FactorResult::maxContribution).sum())
        .isEqualTo(100);
  }

  @Test
  void suspiciousSubmissionReachesHighRiskAndEachFactorIsCapped() {
    Offer offer =
        new Offer(
            "СКИДКА 95!!! пишите @promo_shop_spb",
            "PERCENT",
            BigDecimal.valueOf(95),
            null,
            null,
            TODAY.minusDays(1));
    DuplicateCheck sameAddress =
        new DuplicateCheck(
            Availability.AVAILABLE,
            List.of(
                new DuplicateCandidate(
                    UUID.randomUUID(), Set.of("SAME_ADDRESS", "SIMILAR_OFFER"), 3)));
    Assessment assessment =
        rules.assess(
            version(null, List.of(offer), List.of()),
            NEW_AUTHOR,
            sameAddress,
            AuthorBotScore.unobserved());

    Map<Factor, Integer> contributions = contributions(assessment);
    assertThat(contributions)
        .containsEntry(Factor.DUPLICATES, 25)
        .containsEntry(Factor.CONDITIONS, 20)
        .containsEntry(Factor.EVIDENCE, 18)
        .containsEntry(Factor.ACTUALITY, 10)
        .containsEntry(Factor.AUTHOR_HISTORY, 0)
        .containsEntry(Factor.BEHAVIOUR, 0);
    assertThat(assessment.score()).isEqualTo(73);
    assertThat(assessment.band()).isEqualTo(Band.HIGH);
    assertThat(codes(assessment, Factor.CONDITIONS))
        .containsExactlyInAnyOrder("PERCENT_IMPLAUSIBLE", "CONTACTS_IN_CONDITIONS", "SHOUTING");
    assertThat(codes(assessment, Factor.EVIDENCE))
        .containsExactlyInAnyOrder("NO_SOURCE_OR_PROOF", "NO_PHOTO");
  }

  @Test
  void duplicatesIgnoreThePlaceBeingChangedAndUseTheStrongestCandidate() {
    UUID ownPlace = UUID.randomUUID();
    DuplicateCheck candidates =
        new DuplicateCheck(
            Availability.AVAILABLE,
            List.of(
                new DuplicateCandidate(ownPlace, Set.of("SAME_ADDRESS"), 0),
                new DuplicateCandidate(UUID.randomUUID(), Set.of("NEARBY"), 30),
                new DuplicateCandidate(UUID.randomUUID(), Set.of("SIMILAR_NAME", "NEARBY"), 12)));
    FactorResult change =
        rules.duplicates(version(ownPlace, List.of(goodOffer()), proofAndPhoto()), candidates);
    assertThat(change.contribution()).isEqualTo(20);
    assertThat(change.rules())
        .extracting(TriggeredRule::code)
        .containsExactly("SIMILAR_NAME_NEARBY");

    FactorResult unavailable =
        rules.duplicates(
            version(null, List.of(goodOffer()), List.of()), DuplicateCheck.unavailable());
    assertThat(unavailable.availability()).isEqualTo(Availability.UNAVAILABLE);
    assertThat(unavailable.contribution()).isZero();
  }

  @Test
  void conditionRulesCoverImpossibleValuesMissingValuesAndShortText() {
    assertThat(
            conditionCodes(
                new Offer(
                    "Скидка для студентов по билету",
                    "PERCENT",
                    BigDecimal.valueOf(120),
                    null,
                    null,
                    null)))
        .containsExactly("PERCENT_OUT_OF_RANGE");
    assertThat(
            conditionCodes(
                new Offer(
                    "Скидка для студентов по билету", "FIXED_AMOUNT", null, null, null, null)))
        .containsExactly("VALUE_MISSING");
    assertThat(conditionCodes(new Offer("скидка", "OTHER", null, null, null, null)))
        .containsExactly("CONDITIONS_TOO_SHORT");
    assertThat(
            conditionCodes(
                new Offer(
                    "Звоните +7 (999) 123-45-67 и получите скидку",
                    "OTHER",
                    null,
                    null,
                    null,
                    null)))
        .containsExactly("CONTACTS_IN_CONDITIONS");
    assertThat(
            conditionCodes(
                new Offer(
                    "Скидка 10 000 - 20 000 рублей на годовой абонемент",
                    "OTHER",
                    null,
                    null,
                    null,
                    null)))
        .isEmpty();
  }

  @Test
  void evidenceLooksAtLinksAndProofsOfEachOffer() {
    Offer shortened =
        new Offer(
            "Скидка 10% по студенческому",
            "PERCENT",
            BigDecimal.TEN,
            new Source("WEBSITE", "http://bit.ly/abc", null),
            null,
            null);
    Offer socialWithoutLink =
        new Offer(
            "Скидка 10% по студенческому",
            "PERCENT", BigDecimal.TEN, new Source("SOCIAL_MEDIA", null, "в группе"), null, null);
    Offer visitWithProof =
        new Offer(
            "Скидка 10% по студенческому",
            "PERCENT", BigDecimal.TEN, new Source("PERSONAL_VISIT", null, null), null, null);
    assertThat(evidenceCodes(List.of(shortened), proofAndPhoto()))
        .containsExactlyInAnyOrder("LINK_SHORTENER", "PLAIN_HTTP_LINK");
    assertThat(evidenceCodes(List.of(socialWithoutLink), proofAndPhoto()))
        .containsExactly("SOURCE_WITHOUT_LINK");
    assertThat(evidenceCodes(List.of(visitWithProof), proofAndPhoto())).isEmpty();
    assertThat(
            evidenceCodes(
                List.of(goodOffer(), visitWithProof),
                List.of(
                    new Attachment(UUID.randomUUID(), "PROOF", 0),
                    new Attachment(UUID.randomUUID(), "PHOTO", null))))
        .containsExactly("NO_SOURCE_OR_PROOF");
  }

  @Test
  void actualityChecksPeriodAgainstToday() {
    assertThat(actualityCodes(TODAY.minusDays(1), null)).isEmpty();
    assertThat(actualityCodes(null, TODAY.minusDays(1))).containsExactly("ALREADY_EXPIRED");
    assertThat(actualityCodes(TODAY.plusDays(5), TODAY.plusDays(2)))
        .containsExactly("INVERTED_PERIOD");
    assertThat(actualityCodes(null, TODAY.plusDays(3))).containsExactly("EXPIRES_SOON");
    assertThat(actualityCodes(TODAY.plusDays(200), null)).containsExactly("STARTS_FAR_AHEAD");
  }

  @Test
  void historyAndBehaviourUseRejectionsBurstsCopiesAndBotScore() {
    assertThat(rules.authorHistory(new AuthorHistory(2, 1, 0)).contribution()).isEqualTo(10);
    assertThat(rules.authorHistory(new AuthorHistory(7, 1, 0)).contribution()).isEqualTo(15);

    FactorResult busy =
        rules.behaviour(
            new AuthorHistory(0, 6, 2),
            new AuthorBotScore(Availability.AVAILABLE, true, 55, false));
    assertThat(busy.rules())
        .extracting(TriggeredRule::code)
        .containsExactly("SUBMISSION_BURST", "CONTENT_COPIED", "AUTHOR_BOT_SCORE");
    assertThat(busy.contribution()).isEqualTo(10);

    FactorResult bot =
        rules.behaviour(NEW_AUTHOR, new AuthorBotScore(Availability.AVAILABLE, true, 90, true));
    assertThat(bot.rules())
        .extracting(TriggeredRule::code)
        .containsExactly("AUTHOR_AUTOMATION_CONFIRMED");

    FactorResult unknown = rules.behaviour(NEW_AUTHOR, AuthorBotScore.unavailable());
    assertThat(unknown.availability()).isEqualTo(Availability.PARTIAL);
    Assessment partial =
        rules.assess(
            version(null, List.of(goodOffer()), proofAndPhoto()),
            NEW_AUTHOR,
            NO_DUPLICATES,
            AuthorBotScore.unavailable());
    assertThat(partial.partial()).isTrue();
  }

  @Test
  void bandsFollowTheDesignThresholds() {
    assertThat(Band.of(29)).isEqualTo(Band.LOW);
    assertThat(Band.of(30)).isEqualTo(Band.MEDIUM);
    assertThat(Band.of(59)).isEqualTo(Band.MEDIUM);
    assertThat(Band.of(60)).isEqualTo(Band.HIGH);
  }

  private List<String> conditionCodes(Offer offer) {
    return rules.conditions(offer, 0).stream().map(TriggeredRule::code).toList();
  }

  private List<String> evidenceCodes(List<Offer> offers, List<Attachment> attachments) {
    return rules.evidence(version(null, offers, attachments)).rules().stream()
        .map(TriggeredRule::code)
        .toList();
  }

  private List<String> actualityCodes(LocalDate from, LocalDate until) {
    return rules.actuality(new Offer("x", "OTHER", null, null, from, until), 0, TODAY).stream()
        .map(TriggeredRule::code)
        .toList();
  }

  private static Map<Factor, Integer> contributions(Assessment assessment) {
    return assessment.factors().stream()
        .collect(Collectors.toMap(FactorResult::factor, FactorResult::contribution));
  }

  private static List<String> codes(Assessment assessment, Factor factor) {
    return assessment.factors().stream()
        .filter(result -> result.factor() == factor)
        .flatMap(result -> result.rules().stream())
        .map(TriggeredRule::code)
        .toList();
  }

  static Offer goodOffer() {
    return new Offer(
        "Скидка 15% на все напитки по студенческому билету",
        "PERCENT",
        BigDecimal.valueOf(15),
        new Source("WEBSITE", "https://coffee.example.org/students", null),
        TODAY.minusDays(10),
        TODAY.plusDays(90));
  }

  static List<Attachment> proofAndPhoto() {
    return List.of(
        new Attachment(UUID.randomUUID(), "PHOTO", null),
        new Attachment(UUID.randomUUID(), "PROOF", 0));
  }

  static SubmissionVersion version(UUID placeId, List<Offer> offers, List<Attachment> attachments) {
    return new SubmissionVersion(
        UUID.randomUUID(),
        UUID.randomUUID(),
        1,
        UUID.randomUUID(),
        "a".repeat(64),
        NOW,
        new SubmissionVersion.Payload(
            new Place(
                placeId,
                "Кофейня Зерно",
                "Санкт-Петербург",
                "Кронверкский пр., 49",
                59.957,
                30.308),
            offers,
            attachments));
  }
}
