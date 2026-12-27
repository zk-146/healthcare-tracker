package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.GoogleHealthApiException;
import com.healthcare.activitytracker.model.integration.ImportedWorkout;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GoogleHealthClientTest {

  private static final LocalDateTime SINCE = LocalDateTime.of(2026, 12, 21, 10, 0);

  private static final String RECORD =
      """
      {"name":"users/1/dataTypes/exercise/dataPoints/a1",
       "exercise":{"exerciseType":"BIKING",
        "interval":{"startTime":"2026-12-20T03:00:00Z","endTime":"2026-12-20T03:45:00Z"},
        "metricsSummary":{"distanceMillimeters":12500000,"caloriesKcal":410.5,
         "averageHeartRateBeatsPerMinute":"142","steps":"30"}}}
      """;

  private HttpServer server;
  private final List<URI> requests = new CopyOnWriteArrayList<>();
  private final List<String> authorizations = new CopyOnWriteArrayList<>();
  private final List<String> responses = new ArrayList<>();
  private volatile int responseStatus = 200;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext(
        "/",
        exchange -> {
          requests.add(exchange.getRequestURI());
          authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
          // The last queued response repeats for any further request.
          String response = responses.get(Math.min(requests.size(), responses.size()) - 1);
          byte[] body = response.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(responseStatus, body.length);
          try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
          }
        });
    server.start();
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  private GoogleHealthClient client() {
    GoogleHealthProperties properties = new GoogleHealthProperties();
    properties.setApiBaseUrl("http://localhost:" + server.getAddress().getPort());
    return new GoogleHealthClient(properties, new ObjectMapper());
  }

  private List<ImportedWorkout> fetch(String... pages) {
    responses.addAll(List.of(pages));
    return client().fetchWorkoutsSince("t", SINCE);
  }

  private static String page(String... records) {
    return "{\"dataPoints\":[" + String.join(",", records) + "]}";
  }

  private static Map<String, String> query(URI uri) {
    Map<String, String> params = new HashMap<>();
    for (String pair : uri.getRawQuery().split("&")) {
      String[] parts = pair.split("=", 2);
      params.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
    }
    return params;
  }

  @Test
  void mapsWorkout() {
    List<ImportedWorkout> workouts = fetch(page(RECORD));

    assertThat(workouts).hasSize(1);
    ImportedWorkout workout = workouts.get(0);
    assertThat(workout.getExternalId()).isEqualTo("users/1/dataTypes/exercise/dataPoints/a1");
    assertThat(workout.getRawType()).isEqualTo("BIKING");
    assertThat(workout.getStartedAt()).isEqualTo(LocalDateTime.of(2026, 12, 20, 3, 0));
    assertThat(workout.getEndedAt()).isEqualTo(LocalDateTime.of(2026, 12, 20, 3, 45));
    assertThat(workout.getDurationMinutes()).isEqualTo(45);
    assertThat(workout.getDistanceKm()).isEqualTo(12.5);
    assertThat(workout.getCaloriesBurned()).isEqualTo(410.5);
    assertThat(workout.getHeartRateAvg()).isEqualTo(142);
    assertThat(workout.getSteps()).isEqualTo(30);
  }

  @Test
  void acceptsInt64SentAsNumbers() {
    String record =
        """
        {"exercise":{"interval":{"startTime":"2026-12-20T03:00:00Z"},
         "metricsSummary":{"averageHeartRateBeatsPerMinute":142,"steps":30}}}
        """;

    ImportedWorkout workout = fetch(page(record)).get(0);

    assertThat(workout.getHeartRateAvg()).isEqualTo(142);
    assertThat(workout.getSteps()).isEqualTo(30);
  }

  @Test
  void sendsCivilStartFilter() {
    fetch("{}");

    assertThat(requests).hasSize(1);
    assertThat(requests.get(0).getPath()).isEqualTo("/v4/users/me/dataTypes/exercise/dataPoints");
    assertThat(query(requests.get(0)))
        .containsOnly(Map.entry("filter", "exercise.interval.civil_start_time >= \"2026-12-20\""));
    assertThat(authorizations).containsExactly("Bearer t");
  }

  @Test
  void followsPages() {
    String second = RECORD.replace("dataPoints/a1", "dataPoints/a2");

    List<ImportedWorkout> workouts =
        fetch("{\"dataPoints\":[" + RECORD + "],\"nextPageToken\":\"p2\"}", page(second));

    assertThat(workouts)
        .extracting(ImportedWorkout::getExternalId)
        .containsExactly(
            "users/1/dataTypes/exercise/dataPoints/a1", "users/1/dataTypes/exercise/dataPoints/a2");
    assertThat(requests).hasSize(2);
    assertThat(query(requests.get(0))).doesNotContainKey("pageToken");
    assertThat(query(requests.get(1)))
        .containsEntry("pageToken", "p2")
        .containsEntry("filter", "exercise.interval.civil_start_time >= \"2026-12-20\"");
  }

  @Test
  void stopsAfterTooManyPages() {
    assertThatThrownBy(() -> fetch("{\"nextPageToken\":\"again\"}"))
        .isInstanceOf(GoogleHealthApiException.class)
        .hasMessageContaining("200 pages");
    assertThat(requests).hasSize(200);
  }

  @Test
  void missingNameGetsStableId() {
    String record = "{\"exercise\":{\"interval\":{\"startTime\":\"2026-12-20T04:00:00+01:00\"}}}";

    assertThat(fetch(page(record)).get(0).getExternalId())
        .isEqualTo("google-health:2026-12-20T03:00");
  }

  @Test
  void skipsRecordWithoutStart() {
    String noStart = "{\"name\":\"x\",\"exercise\":{\"exerciseType\":\"RUNNING\"}}";
    String badStart = "{\"exercise\":{\"interval\":{\"startTime\":\"yesterday\"}}}";

    assertThat(fetch(page(noStart, badStart, RECORD)))
        .extracting(ImportedWorkout::getExternalId)
        .containsExactly("users/1/dataTypes/exercise/dataPoints/a1");
  }

  @Test
  void missingMetricsAreNull() {
    String record = "{\"exercise\":{\"interval\":{\"startTime\":\"2026-12-20T03:00:00Z\"}}}";

    ImportedWorkout workout = fetch(page(record)).get(0);

    assertThat(workout.getRawType()).isNull();
    assertThat(workout.getEndedAt()).isNull();
    assertThat(workout.getDurationMinutes()).isNull();
    assertThat(workout.getDistanceKm()).isNull();
    assertThat(workout.getCaloriesBurned()).isNull();
    assertThat(workout.getHeartRateAvg()).isNull();
    assertThat(workout.getSteps()).isNull();
  }

  @Test
  void httpErrorThrows() {
    responseStatus = 403;

    assertThatThrownBy(() -> fetch("{\"error\":\"secret-body\"}"))
        .isInstanceOf(GoogleHealthApiException.class)
        .hasMessageContaining("HTTP 403")
        .hasMessageNotContaining("secret-body")
        .hasNoCause();
  }

  @Test
  void badJsonThrows() {
    assertThatThrownBy(() -> fetch("secret-body"))
        .isInstanceOf(GoogleHealthApiException.class)
        .hasMessageContaining("unreadable")
        .hasMessageNotContaining("secret-body")
        .hasNoCause();
  }

  @Test
  void emptyBodyThrows() {
    assertThatThrownBy(() -> fetch(""))
        .isInstanceOf(GoogleHealthApiException.class)
        .hasMessageContaining("unreadable");
  }

  @Test
  void transportFailureThrows() {
    GoogleHealthClient client = client();
    server.stop(0);

    assertThatThrownBy(() -> client.fetchWorkoutsSince("t", SINCE))
        .isInstanceOf(GoogleHealthApiException.class)
        .hasMessageContaining("transport")
        .hasMessageNotContaining("HTTP")
        .hasNoCause();
  }
}
