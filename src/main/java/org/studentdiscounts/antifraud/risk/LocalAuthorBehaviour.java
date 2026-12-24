package org.studentdiscounts.antifraud.risk;

import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.studentdiscounts.antifraud.botscoring.ActivityStore;
import org.studentdiscounts.antifraud.botscoring.SubjectType;
import org.studentdiscounts.antifraud.risk.RiskModel.AuthorBotScore;
import org.studentdiscounts.antifraud.risk.RiskModel.Availability;

public class LocalAuthorBehaviour implements AuthorBehaviour {
  private final ActivityStore store;

  public LocalAuthorBehaviour(ActivityStore store) {
    this.store = store;
  }

  @Override
  public AuthorBotScore botScore(UUID authorId) {
    try {
      return store
          .profile(SubjectType.USER, authorId.toString())
          .map(profile ->
              new AuthorBotScore(
                  Availability.AVAILABLE, true, profile.score(), profile.confirmed()))
          .orElse(AuthorBotScore.unobserved());
    } catch (DataAccessException unavailable) {
      return AuthorBotScore.unavailable();
    }
  }
}
