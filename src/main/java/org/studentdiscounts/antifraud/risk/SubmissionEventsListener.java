package org.studentdiscounts.antifraud.risk;

import org.springframework.kafka.annotation.KafkaListener;

public class SubmissionEventsListener {
  private final RiskAssessor assessor;

  public SubmissionEventsListener(RiskAssessor assessor) {
    this.assessor = assessor;
  }

  @KafkaListener(
      id = "antifraud-risk",
      topics = "${antifraud.risk.events-topic}",
      groupId = "${antifraud.risk.group-id}")
  public void onSubmissionEvent(String message) {
    assessor.handle(message);
  }
}
