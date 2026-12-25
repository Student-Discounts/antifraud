package org.studentdiscounts.antifraud.risk;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record SubmissionVersion(
    UUID submissionId,
    UUID versionId,
    int versionNo,
    UUID authorId,
    String contentSha256,
    Instant occurredAt,
    Payload payload) {
  public record Payload(Place place, List<Offer> offers, List<Attachment> attachments) {
    public Payload {
      offers = offers == null ? List.of() : List.copyOf(offers);
      attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }
  }

  public record Place(
      UUID id, String name, String city, String addressLine, Double lat, Double lon) {}

  public record Offer(
      String conditions,
      String discountType,
      BigDecimal discountValue,
      Source source,
      LocalDate validFrom,
      LocalDate validUntil) {}

  public record Source(String type, String url, String note) {}

  public record Attachment(UUID mediaAssetId, String purpose, Integer offerIndex) {}
}
