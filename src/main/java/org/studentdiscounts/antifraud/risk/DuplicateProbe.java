package org.studentdiscounts.antifraud.risk;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.studentdiscounts.antifraud.risk.RiskModel.Availability;
import org.studentdiscounts.antifraud.risk.RiskModel.DuplicateCandidate;
import org.studentdiscounts.antifraud.risk.RiskModel.DuplicateCheck;
import tools.jackson.databind.JsonNode;

public class DuplicateProbe {
  private static final Logger LOG = LoggerFactory.getLogger(DuplicateProbe.class);
  private static final int CANDIDATES = 5;
  private final RestClient catalog;

  public DuplicateProbe(RestClient catalog) {
    this.catalog = catalog;
  }

  public DuplicateCheck check(SubmissionVersion.Payload payload) {
    SubmissionVersion.Place place = payload.place();
    if (place == null || place.lat() == null || place.lon() == null) {
      return DuplicateCheck.unavailable();
    }
    String conditions =
        payload.offers().isEmpty() || payload.offers().getFirst().conditions() == null
            ? null
            : cut(payload.offers().getFirst().conditions(), 2000);
    try {
      JsonNode body =
          catalog
              .get()
              .uri(uri ->
                  uri.path("/api/v1/catalog/places/duplicates")
                      .queryParam("lat", place.lat())
                      .queryParam("lon", place.lon())
                      .queryParamIfPresent("name", optional(cut(place.name(), 200)))
                      .queryParamIfPresent("addressLine", optional(cut(place.addressLine(), 300)))
                      .queryParamIfPresent("conditions", optional(conditions))
                      .queryParam("limit", CANDIDATES)
                      .build())
              .retrieve()
              .body(JsonNode.class);
      return new DuplicateCheck(Availability.AVAILABLE, candidates(body));
    } catch (RestClientException | IllegalArgumentException unavailable) {
      LOG.warn("Duplicate lookup unavailable: {}", unavailable.getClass().getSimpleName());
      return DuplicateCheck.unavailable();
    }
  }

  private static List<DuplicateCandidate> candidates(JsonNode body) {
    List<DuplicateCandidate> result = new ArrayList<>();
    if (body == null) return result;
    for (JsonNode candidate : body.path("candidates")) {
      Set<String> reasons = new HashSet<>();
      candidate.path("reasons").forEach(reason -> reasons.add(reason.asString()));
      String placeId = candidate.path("placeId").asString("");
      if (placeId.isEmpty()) continue;
      result.add(
          new DuplicateCandidate(
              UUID.fromString(placeId), reasons, candidate.path("distanceMeters").asInt(0)));
    }
    return result;
  }

  private static java.util.Optional<String> optional(String value) {
    return value == null || value.isBlank()
        ? java.util.Optional.empty()
        : java.util.Optional.of(value);
  }

  private static String cut(String value, int max) {
    if (value == null) return null;
    return value.length() <= max ? value : value.substring(0, max);
  }
}
