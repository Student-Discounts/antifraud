package org.studentdiscounts.antifraud.risk;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.studentdiscounts.antifraud.risk.RiskModel.AuthorBotScore;
import org.studentdiscounts.antifraud.risk.RiskModel.Availability;
import tools.jackson.databind.JsonNode;

public class RemoteAuthorBehaviour implements AuthorBehaviour {
  private final RestClient botScoring;

  public RemoteAuthorBehaviour(RestClient botScoring) {
    this.botScoring = botScoring;
  }

  @Override
  public AuthorBotScore botScore(UUID authorId) {
    try {
      JsonNode profile =
          botScoring
              .get()
              .uri("/internal/v1/bot-scores/users/{id}", authorId)
              .retrieve()
              .body(JsonNode.class);
      if (profile == null) return AuthorBotScore.unavailable();
      return new AuthorBotScore(
          Availability.AVAILABLE,
          true,
          profile.path("score").asInt(0),
          profile.path("confirmed").asBoolean(false));
    } catch (HttpClientErrorException failure) {
      return failure.getStatusCode() == HttpStatus.NOT_FOUND
          ? AuthorBotScore.unobserved()
          : AuthorBotScore.unavailable();
    } catch (RestClientException unavailable) {
      return AuthorBotScore.unavailable();
    }
  }
}
