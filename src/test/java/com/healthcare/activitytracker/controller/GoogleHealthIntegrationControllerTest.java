package com.healthcare.activitytracker.controller;

import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.config.SecurityConfig;
import com.healthcare.activitytracker.model.entity.GoogleHealthConnection;
import com.healthcare.activitytracker.model.enums.ConnectionStatus;
import com.healthcare.activitytracker.service.AuthService;
import com.healthcare.activitytracker.service.GoogleHealthConnectionService;
import com.healthcare.activitytracker.service.GoogleHealthConnectionSyncer;
import com.healthcare.activitytracker.service.GoogleHealthOAuthService;
import com.healthcare.activitytracker.service.GoogleHealthOAuthService.RefreshTokenRevokedException;
import com.healthcare.activitytracker.service.TokenBlacklistService;
import com.healthcare.activitytracker.util.JwtUtil;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(GoogleHealthIntegrationController.class)
@Import(SecurityConfig.class)
@ActiveProfiles("test")
class GoogleHealthIntegrationControllerTest {

  @Autowired MockMvc mockMvc;
  @MockBean GoogleHealthOAuthService oauthService;
  @MockBean GoogleHealthConnectionService connectionService;
  @MockBean GoogleHealthConnectionSyncer syncer;
  @MockBean GoogleHealthProperties properties;
  @MockBean AuthService authService;
  @MockBean JwtUtil jwtUtil;
  @MockBean TokenBlacklistService tokenBlacklistService;

  private static RequestPostProcessor uuidUser(UUID userId) {
    Authentication auth =
        new UsernamePasswordAuthenticationToken(userId, null, Collections.emptyList());
    return authentication(auth);
  }

  @Test
  void connect_returnsAuthorizationUrlWhenEnabled() throws Exception {
    UUID userId = UUID.randomUUID();
    when(properties.isEnabled()).thenReturn(true);
    when(oauthService.buildAuthorizationUrl(userId))
        .thenReturn("https://accounts.google.com/o/oauth2/v2/auth?state=abc");

    mockMvc
        .perform(get("/api/v1/integrations/google-health/connect").with(uuidUser(userId)))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.authorizationUrl")
                .value("https://accounts.google.com/o/oauth2/v2/auth?state=abc"));
  }

  @Test
  void connect_returns503WhenIntegrationDisabled() throws Exception {
    when(properties.isEnabled()).thenReturn(false);

    mockMvc
        .perform(
            get("/api/v1/integrations/google-health/connect").with(uuidUser(UUID.randomUUID())))
        .andExpect(status().isServiceUnavailable());
  }

  @Test
  void connect_requiresAuthentication() throws Exception {
    mockMvc
        .perform(get("/api/v1/integrations/google-health/connect"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void callback_completesConnectionAndReturnsSuccessMessage() throws Exception {
    when(properties.isEnabled()).thenReturn(true);

    mockMvc
        .perform(
            get("/api/v1/integrations/google-health/callback")
                .param("code", "auth-code")
                .param("state", "the-state"))
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .string("Fitbit (Google Health) connected. You can close this window."));

    verify(connectionService).completeConnection("auth-code", "the-state");
  }

  private static Stream<Arguments> missingScopes() {
    String prefix = "https://www.googleapis.com/auth/googlehealth.";
    String activity = prefix + "activity_and_fitness.readonly";
    String health = prefix + "health_metrics_and_measurements.readonly";
    String sleep = prefix + "sleep.readonly";
    return Stream.of(
        arguments(
            List.of(sleep),
            "Connected, but sleep was not allowed. Disconnect and connect again to add it."),
        arguments(
            List.of(activity),
            "Connected, but workouts and steps were not allowed."
                + " Disconnect and connect again to add them."),
        arguments(
            List.of(activity, sleep),
            "Connected, but workouts and steps, and sleep were not allowed."
                + " Disconnect and connect again to add them."),
        arguments(
            List.of(activity, health, sleep),
            "Connected, but workouts and steps, heart and other health numbers, and sleep were not"
                + " allowed. Disconnect and connect again to add them."),
        arguments(
            List.of("https://example.com/unknown-scope"),
            "Connected, but other data was not allowed."
                + " Disconnect and connect again to add it."));
  }

  @ParameterizedTest
  @MethodSource("missingScopes")
  void callback_namesTheDataThatWasNotAllowed(List<String> missing, String text) throws Exception {
    when(properties.isEnabled()).thenReturn(true);
    when(connectionService.completeConnection("auth-code", "the-state")).thenReturn(missing);

    mockMvc
        .perform(
            get("/api/v1/integrations/google-health/callback")
                .param("code", "auth-code")
                .param("state", "the-state"))
        .andExpect(status().isOk())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .string(text));
  }

  @Test
  void callback_returnsBadRequestWhenGoogleReportsError() throws Exception {
    when(properties.isEnabled()).thenReturn(true);

    mockMvc
        .perform(
            get("/api/v1/integrations/google-health/callback")
                .param("error", "any text from the link"))
        .andExpect(status().isBadRequest())
        .andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .string(
                    "Google did not approve the connection. Go back to the app and try again."));
  }

  @Test
  void callback_returns503WhenIntegrationDisabled() throws Exception {
    when(properties.isEnabled()).thenReturn(false);

    mockMvc
        .perform(get("/api/v1/integrations/google-health/callback").param("code", "auth-code"))
        .andExpect(status().isServiceUnavailable());
  }

  @Test
  void status_returnsConnectedDetailsWhenConnectionExists() throws Exception {
    UUID userId = UUID.randomUUID();
    LocalDateTime lastSynced = LocalDateTime.now().minusHours(2);
    GoogleHealthConnection connection =
        GoogleHealthConnection.builder()
            .status(ConnectionStatus.CONNECTED)
            .lastSyncedAt(lastSynced)
            .build();
    when(connectionService.findConnection(userId)).thenReturn(Optional.of(connection));

    mockMvc
        .perform(get("/api/v1/integrations/google-health/status").with(uuidUser(userId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.connected").value(true))
        .andExpect(jsonPath("$.status").value("CONNECTED"));
  }

  @Test
  void status_returnsNotConnectedWhenNoConnection() throws Exception {
    UUID userId = UUID.randomUUID();
    when(connectionService.findConnection(userId)).thenReturn(Optional.empty());

    mockMvc
        .perform(get("/api/v1/integrations/google-health/status").with(uuidUser(userId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.connected").value(false));
  }

  @Test
  void disconnect_removesConnectionAndReturnsNoContent() throws Exception {
    UUID userId = UUID.randomUUID();

    mockMvc
        .perform(delete("/api/v1/integrations/google-health").with(uuidUser(userId)))
        .andExpect(status().isNoContent());

    verify(connectionService).disconnect(userId);
  }

  @Test
  void sync_returns200_withTheImportCountAndNewWatermark() throws Exception {
    UUID userId = UUID.randomUUID();
    GoogleHealthConnection connection =
        GoogleHealthConnection.builder()
            .status(ConnectionStatus.CONNECTED)
            .lastSyncedAt(LocalDateTime.of(2026, 9, 13, 8, 0))
            .build();
    when(properties.isEnabled()).thenReturn(true);
    when(connectionService.findConnection(userId)).thenReturn(Optional.of(connection));
    when(syncer.syncConnection(connection)).thenReturn(3);

    mockMvc
        .perform(post("/api/v1/integrations/google-health/sync").with(uuidUser(userId)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.imported").value(3))
        .andExpect(jsonPath("$.lastSyncedAt").value("2026-09-13T08:00:00"));
  }

  @Test
  void sync_returns503_whenTheIntegrationIsDisabled() throws Exception {
    when(properties.isEnabled()).thenReturn(false);

    mockMvc
        .perform(post("/api/v1/integrations/google-health/sync").with(uuidUser(UUID.randomUUID())))
        .andExpect(status().isServiceUnavailable());
  }

  @Test
  void sync_returns404_whenTheUserHasNoConnection() throws Exception {
    UUID userId = UUID.randomUUID();
    when(properties.isEnabled()).thenReturn(true);
    when(connectionService.findConnection(userId)).thenReturn(Optional.empty());

    mockMvc
        .perform(post("/api/v1/integrations/google-health/sync").with(uuidUser(userId)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("No Google Health connection for this user"));

    verify(connectionService).findConnection(userId);
  }

  @Test
  void sync_returns409_whenTheRefreshTokenHasBeenRevoked() throws Exception {
    UUID userId = UUID.randomUUID();
    GoogleHealthConnection connection =
        GoogleHealthConnection.builder().status(ConnectionStatus.CONNECTED).build();
    when(properties.isEnabled()).thenReturn(true);
    when(connectionService.findConnection(userId)).thenReturn(Optional.of(connection));
    when(syncer.syncConnection(connection))
        .thenThrow(new RefreshTokenRevokedException("revoked", new RuntimeException()));

    mockMvc
        .perform(post("/api/v1/integrations/google-health/sync").with(uuidUser(userId)))
        .andExpect(status().isConflict())
        .andExpect(
            jsonPath("$.error")
                .value("Google Health authorization has expired; reconnect the integration"));
  }

  @Test
  void sync_returns409_withoutCallingGoogle_whenTheConnectionAlreadyNeedsReconnect()
      throws Exception {
    UUID userId = UUID.randomUUID();
    GoogleHealthConnection connection =
        GoogleHealthConnection.builder().status(ConnectionStatus.NEEDS_RECONNECT).build();
    when(properties.isEnabled()).thenReturn(true);
    when(connectionService.findConnection(userId)).thenReturn(Optional.of(connection));

    mockMvc
        .perform(post("/api/v1/integrations/google-health/sync").with(uuidUser(userId)))
        .andExpect(status().isConflict())
        .andExpect(
            jsonPath("$.error")
                .value("Google Health authorization has expired; reconnect the integration"));

    verifyNoInteractions(syncer);
  }

  @Test
  void sync_returns401_whenUnauthenticated() throws Exception {
    mockMvc
        .perform(post("/api/v1/integrations/google-health/sync"))
        .andExpect(status().isUnauthorized());
  }
}
