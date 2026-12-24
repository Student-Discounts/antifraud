package org.studentdiscounts.antifraud.risk;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

final class SubmissionEvents {
  static final String SUBMITTED = "SubmissionSubmitted";
  static final String VERSION_CREATED = "SubmissionVersionCreated";
  static final String STATUS_CHANGED = "SubmissionStatusChanged";

  private SubmissionEvents() {}

  record Envelope(
      UUID eventId, String eventType, Instant occurredAt, String correlationId, JsonNode data) {}

  static Envelope envelope(JsonNode event) {
    return new Envelope(
        UUID.fromString(required(event, "eventId").asString()),
        required(event, "eventType").asString(),
        Instant.parse(required(event, "occurredAt").asString()),
        event.path("correlationId").asString(""),
        required(event, "data"));
  }

  static SubmissionVersion version(Envelope envelope) {
    JsonNode data = envelope.data();
    JsonNode payload = required(data, "payload");
    return new SubmissionVersion(
        uuid(required(data, "submissionId")),
        uuid(required(data, "versionId")),
        required(data, "versionNo").asInt(),
        uuid(required(data, "authorId")),
        required(data, "contentSha256").asString(),
        envelope.occurredAt(),
        new SubmissionVersion.Payload(
            place(payload.path("place")), offers(payload), attachments(payload)));
  }

  private static SubmissionVersion.Place place(JsonNode place) {
    if (place.isMissingNode() || place.isNull()) return null;
    JsonNode location = place.path("location");
    return new SubmissionVersion.Place(
        optionalUuid(place.path("id")),
        text(place.path("name")),
        text(place.path("city")),
        text(place.path("addressLine")),
        location.path("lat").isNumber() ? location.path("lat").asDouble() : null,
        location.path("lon").isNumber() ? location.path("lon").asDouble() : null);
  }

  private static List<SubmissionVersion.Offer> offers(JsonNode payload) {
    List<SubmissionVersion.Offer> offers = new ArrayList<>();
    for (JsonNode offer : payload.path("offers")) {
      JsonNode source = offer.path("source");
      offers.add(
          new SubmissionVersion.Offer(
              text(offer.path("conditions")),
              text(offer.path("discountType")),
              offer.path("discountValue").isNumber()
                  ? new BigDecimal(offer.path("discountValue").asString())
                  : null,
              source.isObject()
                  ? new SubmissionVersion.Source(
                      text(source.path("type")),
                      text(source.path("url")),
                      text(source.path("note")))
                  : null,
              date(offer.path("validFrom")),
              date(offer.path("validUntil"))));
    }
    return offers;
  }

  private static List<SubmissionVersion.Attachment> attachments(JsonNode payload) {
    List<SubmissionVersion.Attachment> attachments = new ArrayList<>();
    for (JsonNode attachment : payload.path("attachments")) {
      attachments.add(
          new SubmissionVersion.Attachment(
              optionalUuid(attachment.path("mediaAssetId")),
              text(attachment.path("purpose")),
              attachment.path("offerIndex").isNumber()
                  ? attachment.path("offerIndex").asInt()
                  : null));
    }
    return attachments;
  }

  private static JsonNode required(JsonNode node, String field) {
    JsonNode value = node.path(field);
    if (value.isMissingNode() || value.isNull()) {
      throw new IllegalArgumentException("Missing " + field);
    }
    return value;
  }

  private static UUID uuid(JsonNode node) {
    return UUID.fromString(node.asString());
  }

  private static UUID optionalUuid(JsonNode node) {
    return node.isString() ? UUID.fromString(node.asString()) : null;
  }

  private static String text(JsonNode node) {
    return node.isString() ? node.asString() : null;
  }

  private static LocalDate date(JsonNode node) {
    return node.isString() ? LocalDate.parse(node.asString()) : null;
  }
}
