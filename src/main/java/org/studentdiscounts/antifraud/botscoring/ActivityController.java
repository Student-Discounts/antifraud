package org.studentdiscounts.antifraud.botscoring;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnBooleanProperty(name = "antifraud.bot-scoring.enabled", matchIfMissing = true)
@RequestMapping("/api/v1/antifraud")
public class ActivityController {
  private final ActivityService activity;
  private final VisitorTokens tokens;
  private final SubjectResolver subjects;

  public ActivityController(
      ActivityService activity, VisitorTokens tokens, SubjectResolver subjects) {
    this.activity = activity;
    this.tokens = tokens;
    this.subjects = subjects;
  }

  public record TokenRequest(@Size(max = 256) String token) {}

  public record ActivityBatch(
      @Size(max = 256) String token,
      @NotNull @Size(min = 1, max = 20) List<@NotNull @Valid ActivityEvent> events,
      @Valid ClientSignalsBody client) {}

  public record ActivityEvent(@NotNull ActivityType type) {}

  public record ClientSignalsBody(
      Boolean webdriver,
      Boolean driverArtifact,
      @Min(0) @Max(16) Integer automationScore,
      @Pattern(regexp = "[0-9a-f]{1,64}") String fingerprint) {}

  @PostMapping("/visitor-tokens")
  ResponseEntity<VisitorTokens.Issued> issue(
      @Valid @RequestBody(required = false) TokenRequest request) {
    VisitorTokens.Verified previous = tokens.verify(request == null ? null : request.token());
    boolean keepVisitor =
        previous.state() == VisitorTokens.State.VALID
            || previous.state() == VisitorTokens.State.EXPIRED;
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(tokens.issue(keepVisitor ? previous.visitorId() : null));
  }

  @PostMapping("/events")
  ResponseEntity<Void> events(
      @Valid @RequestBody ActivityBatch batch,
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
      HttpServletRequest request) {
    ClientSignalsBody client = batch.client();
    activity.record(
        request,
        new ActivityService.Activity(
            batch.token(),
            batch.events().stream().map(ActivityEvent::type).toList(),
            client == null
                ? ClientSignals.absent()
                : ClientSignals.of(
                    client.webdriver(),
                    client.driverArtifact(),
                    client.automationScore(),
                    client.fingerprint()),
            subjects.userOf(authorization)));
    return ResponseEntity.accepted().build();
  }

  @GetMapping("/trap")
  ResponseEntity<Void> trap(HttpServletRequest request) {
    if (topLevelNavigation(request)) activity.recordDecoy(request);
    return ResponseEntity.noContent()
        .cacheControl(CacheControl.noStore())
        .header("X-Robots-Tag", "noindex, nofollow")
        .build();
  }

  static boolean topLevelNavigation(HttpServletRequest request) {
    String destination = request.getHeader("Sec-Fetch-Dest");
    String mode = request.getHeader("Sec-Fetch-Mode");
    if (destination == null && mode == null) return true;
    return "document".equals(destination) && "navigate".equals(mode);
  }
}
