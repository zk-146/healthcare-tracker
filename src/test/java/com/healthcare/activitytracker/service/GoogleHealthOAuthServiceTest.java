package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.service.GoogleHealthOAuthService.RefreshTokenRevokedException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.util.UriComponentsBuilder;

/** Covers the CSRF {@code state} lifecycle: single use, expiry, and eviction. */
class GoogleHealthOAuthServiceTest {

  private final AtomicLong clock = new AtomicLong(1_000_000L);
  private final GoogleHealthProperties properties = new GoogleHealthProperties();
  private GoogleHealthOAuthService service;

  @BeforeEach
  void setUp() {
    service = new GoogleHealthOAuthService(properties, new ObjectMapper(), clock::get);
  }

  private String issueStateFor(UUID userId) {
    String url = service.buildAuthorizationUrl(userId);
    String state =
        UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst("state");
    assertThat(state).isNotBlank();
    return state;
  }

  @Test
  void consentUrlRequestsHealthScopes() {
    String url = service.buildAuthorizationUrl(UUID.randomUUID());

    assertThat(decodedParams(url).get("scope").split(" "))
        .containsExactly(
            "https://www.googleapis.com/auth/googlehealth.activity_and_fitness.readonly",
            "https://www.googleapis.com/auth/googlehealth.health_metrics_and_measurements.readonly",
            "https://www.googleapis.com/auth/googlehealth.sleep.readonly");
  }

  @Test
  void consentUrlIsEncodedAndEveryParameterDecodesToItsValue() {
    properties.setClientId("client+1.apps.googleusercontent.com");
    properties.setRedirectUri("https://app.example.com/callback?from=a+b&x=1");

    UUID userId = UUID.randomUUID();
    String url = service.buildAuthorizationUrl(userId);

    assertThat(url).startsWith(properties.getAuthUri() + "?").contains("%20").doesNotContain(" ");
    Map<String, String> params = decodedParams(url);
    assertThat(service.consumeStateToUserId(params.remove("state"))).isEqualTo(userId);
    assertThat(params)
        .containsExactlyInAnyOrderEntriesOf(
            Map.of(
                "client_id", properties.getClientId(),
                "redirect_uri", properties.getRedirectUri(),
                "response_type", "code",
                "scope", String.join(" ", properties.getScopes()),
                "access_type", "offline",
                "prompt", "consent",
                "include_granted_scopes", "true"));
  }

  private static Map<String, String> decodedParams(String url) {
    Map<String, String> params = new HashMap<>();
    for (String param : url.substring(url.indexOf('?') + 1).split("&")) {
      String[] parts = param.split("=", 2);
      params.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
    }
    return params;
  }

  @Test
  void tokenRequestsHaveTheSameTimeoutsAsTheHealthClient() {
    // Read from the client itself, because waiting for the real limits would take half a minute.
    assertThat(timeouts(service))
        .containsExactly(5_000, 30_000)
        .isEqualTo(timeouts(new GoogleHealthClient(properties, new ObjectMapper())));
  }

  private static List<Object> timeouts(Object owner) {
    Object restClient = ReflectionTestUtils.getField(owner, "restClient");
    Object requestFactory = ReflectionTestUtils.getField(restClient, "clientRequestFactory");
    return List.of(
        ReflectionTestUtils.getField(requestFactory, "connectTimeout"),
        ReflectionTestUtils.getField(requestFactory, "readTimeout"));
  }

  @Test
  void aRefusedRefreshTokenIsReportedAsRevoked() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/token",
        exchange -> {
          byte[] body = "{\"error\":\"invalid_grant\"}".getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(400, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
    try {
      properties.setTokenUri("http://localhost:" + server.getAddress().getPort() + "/token");

      assertThatThrownBy(() -> service.refresh("refresh-token"))
          .isInstanceOf(RefreshTokenRevokedException.class);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void stateRoundTripsToTheIssuingUser() {
    UUID userId = UUID.randomUUID();
    assertThat(service.consumeStateToUserId(issueStateFor(userId))).isEqualTo(userId);
  }

  @Test
  void stateCannotBeReplayed() {
    String state = issueStateFor(UUID.randomUUID());
    service.consumeStateToUserId(state);

    assertThatThrownBy(() -> service.consumeStateToUserId(state))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void rejectsUnknownAndNullState() {
    assertThatThrownBy(() -> service.consumeStateToUserId("never-issued"))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> service.consumeStateToUserId(null))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void rejectsStateOlderThanTheTtlEvenBeforeTheSweepRuns() {
    String state = issueStateFor(UUID.randomUUID());
    clock.addAndGet(GoogleHealthOAuthService.STATE_TTL_MS + 1);

    assertThatThrownBy(() -> service.consumeStateToUserId(state))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void evictionDropsAbandonedStates() {
    String abandoned = issueStateFor(UUID.randomUUID());
    clock.addAndGet(GoogleHealthOAuthService.STATE_TTL_MS + 1);

    UUID freshUser = UUID.randomUUID();
    String fresh = issueStateFor(freshUser);
    service.evictExpiredStates();

    // The abandoned entry is gone; the one still inside its window survives the sweep.
    assertThatThrownBy(() -> service.consumeStateToUserId(abandoned))
        .isInstanceOf(IllegalStateException.class);
    assertThat(service.consumeStateToUserId(fresh)).isEqualTo(freshUser);
  }
}
