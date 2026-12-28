package com.healthcare.activitytracker.controller;

import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.ResourceConflictException;
import com.healthcare.activitytracker.exception.ResourceNotFoundException;
import com.healthcare.activitytracker.model.dto.GoogleHealthStatusResponse;
import com.healthcare.activitytracker.model.dto.GoogleHealthSyncResponse;
import com.healthcare.activitytracker.model.entity.GoogleHealthConnection;
import com.healthcare.activitytracker.model.enums.ConnectionStatus;
import com.healthcare.activitytracker.service.GoogleHealthConnectionService;
import com.healthcare.activitytracker.service.GoogleHealthConnectionSyncer;
import com.healthcare.activitytracker.service.GoogleHealthOAuthService;
import com.healthcare.activitytracker.service.GoogleHealthOAuthService.RefreshTokenRevokedException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints for linking the owner's Fitbit Air account via the Google Health API.
 *
 * <p>Flow: {@code GET /connect} returns the Google consent URL → the owner approves in a browser →
 * Google redirects to {@code GET /callback}, which stores the tokens. The callback is the only
 * unauthenticated endpoint here (Google's redirect carries no JWT); it is protected instead by the
 * one-time CSRF {@code state}. Imports thereafter happen on the scheduled background sync.
 */
@Tag(
    name = "Google Health Integration",
    description = "Link a Fitbit account via the Google Health API")
@RestController
@RequestMapping("/api/v1/integrations/google-health")
public class GoogleHealthIntegrationController {

  /** What each scope gives access to, in the words shown to the owner. */
  private static final Map<String, String> SCOPE_NAMES =
      Map.of(
          "https://www.googleapis.com/auth/googlehealth.activity_and_fitness.readonly",
          "workouts and steps",
          "https://www.googleapis.com/auth/googlehealth.health_metrics_and_measurements.readonly",
          "heart and other health numbers",
          "https://www.googleapis.com/auth/googlehealth.sleep.readonly",
          "sleep");

  private final GoogleHealthOAuthService oauthService;
  private final GoogleHealthConnectionService connectionService;
  private final GoogleHealthConnectionSyncer syncer;
  private final GoogleHealthProperties properties;

  public GoogleHealthIntegrationController(
      GoogleHealthOAuthService oauthService,
      GoogleHealthConnectionService connectionService,
      GoogleHealthConnectionSyncer syncer,
      GoogleHealthProperties properties) {
    this.oauthService = oauthService;
    this.connectionService = connectionService;
    this.syncer = syncer;
    this.properties = properties;
  }

  /** Returns the Google consent URL the owner should open to authorize access. */
  @Operation(summary = "Begin linking: get the Google authorization URL")
  @GetMapping("/connect")
  public ResponseEntity<Map<String, String>> connect(Authentication auth) {
    requireEnabled();
    UUID userId = (UUID) auth.getPrincipal();
    String url = oauthService.buildAuthorizationUrl(userId);
    return ResponseEntity.ok(Map.of("authorizationUrl", url));
  }

  /** OAuth redirect target. Unauthenticated; secured by the one-time {@code state}. */
  @Operation(summary = "OAuth callback (redirected to by Google)")
  @GetMapping("/callback")
  public ResponseEntity<String> callback(
      @RequestParam(required = false) String code,
      @RequestParam(required = false) String state,
      @RequestParam(required = false) String error) {
    requireEnabled();
    if (error != null) {
      return ResponseEntity.badRequest()
          .contentType(MediaType.TEXT_PLAIN)
          .body("Google did not approve the connection. Go back to the app and try again.");
    }
    List<String> missingScopes = connectionService.completeConnection(code, state);
    return ResponseEntity.ok()
        .contentType(MediaType.TEXT_PLAIN)
        .body(
            missingScopes.isEmpty()
                ? "Fitbit (Google Health) connected. You can close this window."
                : describeMissing(missingScopes));
  }

  private static String describeMissing(List<String> missingScopes) {
    List<String> names =
        missingScopes.stream()
            .map(scope -> SCOPE_NAMES.getOrDefault(scope, "other data"))
            .distinct()
            .toList();
    int last = names.size() - 1;
    // The names contain "and" themselves, so a comma comes before the one that joins them.
    String list =
        last == 0
            ? names.get(0)
            : String.join(", ", names.subList(0, last)) + ", and " + names.get(last);
    // The names of several kinds of data are plural, "sleep" and "other data" are not.
    boolean plural = last > 0 || list.contains(" and ");
    return "Connected, but "
        + list
        + (plural ? " were" : " was")
        + " not allowed. Disconnect and connect again to add "
        + (plural ? "them." : "it.");
  }

  /** Reports whether the integration is linked and when it last synced. */
  @Operation(summary = "Get integration status")
  @GetMapping("/status")
  public ResponseEntity<GoogleHealthStatusResponse> status(Authentication auth) {
    UUID userId = (UUID) auth.getPrincipal();
    Optional<GoogleHealthConnection> connection = connectionService.findConnection(userId);
    GoogleHealthStatusResponse body =
        connection
            .map(
                c ->
                    GoogleHealthStatusResponse.builder()
                        .connected(true)
                        .status(c.getStatus())
                        .lastSyncedAt(c.getLastSyncedAt())
                        .build())
            .orElseGet(() -> GoogleHealthStatusResponse.builder().connected(false).build());
    return ResponseEntity.ok(body);
  }

  /** Unlinks the integration, deleting stored tokens. */
  @Operation(summary = "Disconnect the integration")
  @DeleteMapping
  public ResponseEntity<Void> disconnect(Authentication auth) {
    UUID userId = (UUID) auth.getPrincipal();
    connectionService.disconnect(userId);
    return ResponseEntity.noContent().build();
  }

  /**
   * Runs a sync immediately rather than waiting for the scheduled poll. Synchronous: it blocks on
   * the Google API call and reports what it imported. Covered by the existing 60/min general API
   * bucket in {@code RateLimitingFilter}. Returns 409 without contacting Google when the connection
   * already needs reconnecting.
   */
  @Operation(summary = "Trigger a Google Health sync now")
  @PostMapping("/sync")
  public ResponseEntity<GoogleHealthSyncResponse> sync(Authentication auth) {
    requireEnabled();
    UUID userId = (UUID) auth.getPrincipal();
    GoogleHealthConnection connection =
        connectionService
            .findConnection(userId)
            .orElseThrow(
                () -> new ResourceNotFoundException("No Google Health connection for this user"));

    // Mirror the scheduler, which only syncs CONNECTED rows. A NEEDS_RECONNECT connection keeps an
    // expired token, so syncing it would call Google, fail, and re-send the reconnect reminder on
    // every request.
    if (connection.getStatus() != ConnectionStatus.CONNECTED) {
      throw new ResourceConflictException(
          "Google Health authorization has expired; reconnect the integration");
    }

    try {
      int imported = syncer.syncConnection(connection);
      return ResponseEntity.ok(
          GoogleHealthSyncResponse.builder()
              .imported(imported)
              .lastSyncedAt(connection.getLastSyncedAt())
              .build());
    } catch (RefreshTokenRevokedException e) {
      // The connection service has already flipped the status and notified; tell the caller to
      // re-link rather than surfacing this as a 500.
      throw new ResourceConflictException(
          "Google Health authorization has expired; reconnect the integration");
    }
  }

  private void requireEnabled() {
    if (!properties.isEnabled()) {
      throw new org.springframework.web.server.ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Google Health integration is disabled");
    }
  }
}
