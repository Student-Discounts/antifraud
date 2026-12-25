package org.studentdiscounts.antifraud.risk;

import java.util.UUID;
import org.studentdiscounts.antifraud.risk.RiskModel.AuthorBotScore;

public interface AuthorBehaviour {
  AuthorBotScore botScore(UUID authorId);
}
