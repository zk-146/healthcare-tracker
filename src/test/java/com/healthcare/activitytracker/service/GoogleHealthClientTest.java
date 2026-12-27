package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.GoogleHealthApiException;
import com.healthcare.activitytracker.model.integration.DailyMetric;
import com.healthcare.activitytracker.model.integration.ImportedSleep;
import com.healthcare.activitytracker.model.integration.ImportedWorkout;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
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

  private static final LocalDate DAY = LocalDate.of(2026, 12, 20);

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
  private final List<String> methods = new CopyOnWriteArrayList<>();
  private final List<String> requestBodies = new CopyOnWriteArrayList<>();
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
          methods.add(exchange.getRequestMethod());
          requestBodies.add(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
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

  private Map<LocalDate, JsonNode> fetchDaily(
      DailyMetric metric, LocalDate from, LocalDate toExclusive, String... pages) {
    responses.addAll(List.of(pages));
    return client().fetchDaily("t", metric, from, toExclusive);
  }

  private static JsonNode json(String text) {
    try {
      return new ObjectMapper().readTree(text);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** A roll-up request body for one day per bucket over {@code [from, toExclusive)}. */
  private static JsonNode rollUpBody(LocalDate from, LocalDate toExclusive) {
    return json(
        """
        {"range":{"start":{"date":{"year":%d,"month":%d,"day":%d}},
                  "end":{"date":{"year":%d,"month":%d,"day":%d}}},
         "windowSizeDays":1}
        """
            .formatted(
                from.getYear(),
                from.getMonthValue(),
                from.getDayOfMonth(),
                toExclusive.getYear(),
                toExclusive.getMonthValue(),
                toExclusive.getDayOfMonth()));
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
  void nonNumericStringIsNull() {
    String record =
        """
        {"exercise":{"interval":{"startTime":"2026-12-20T03:00:00Z"},
         "metricsSummary":{"caloriesKcal":"lots","steps":""}}}
        """;

    ImportedWorkout workout = fetch(page(record)).get(0);

    assertThat(workout.getCaloriesBurned()).isNull();
    assertThat(workout.getSteps()).isNull();
  }

  @Test
  void nonFiniteNumberIsNull() {
    String record =
        """
        {"exercise":{"interval":{"startTime":"2026-12-20T03:00:00Z"},
         "metricsSummary":{"distanceMillimeters":"Infinity","caloriesKcal":"NaN",
          "averageHeartRateBeatsPerMinute":"-Infinity","steps":"NaN"}}}
        """;

    ImportedWorkout workout = fetch(page(record)).get(0);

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

  @Test
  void rollsUpByCivilDay() {
    String response =
        """
        {"rollupDataPoints":[
          {"civilStartTime":{"date":{"year":2026,"month":12,"day":20}},"steps":{"countSum":"4000"}},
          {"civilStartTime":{"date":{"year":2026,"month":12,"day":21}},"steps":{"countSum":"0"}},
          {"civilStartTime":{"date":{"year":2026,"month":12,"day":22}}},
          {"steps":{"countSum":"9"}}]}
        """;

    Map<LocalDate, JsonNode> days = fetchDaily(DailyMetric.STEPS, DAY, DAY.plusDays(3), response);

    assertThat(days)
        .containsOnly(
            Map.entry(DAY, json("{\"countSum\":\"4000\"}")),
            Map.entry(DAY.plusDays(1), json("{\"countSum\":\"0\"}")));
    assertThat(methods).containsExactly("POST");
    assertThat(requests.get(0).getPath())
        .isEqualTo("/v4/users/me/dataTypes/steps/dataPoints:dailyRollUp");
    assertThat(json(requestBodies.get(0))).isEqualTo(rollUpBody(DAY, DAY.plusDays(3)));
    assertThat(authorizations).containsExactly("Bearer t");
  }

  @Test
  void splitsHeartRateRollUpIntoFourteenDayRequests() {
    fetchDaily(DailyMetric.HEART_RATE, DAY, DAY.plusDays(32), "{}");

    assertThat(requestBodies)
        .extracting(GoogleHealthClientTest::json)
        .containsExactly(
            rollUpBody(DAY, DAY.plusDays(14)),
            rollUpBody(DAY.plusDays(14), DAY.plusDays(28)),
            rollUpBody(DAY.plusDays(28), DAY.plusDays(32)));
  }

  @Test
  void splitsTotalCaloriesRollUpIntoFourteenDayRequests() {
    fetchDaily(DailyMetric.TOTAL_CALORIES, DAY, DAY.plusDays(15), "{}");

    assertThat(requests).hasSize(2);
  }

  @Test
  void splitsOtherRollUpsIntoNinetyDayRequests() {
    fetchDaily(DailyMetric.DISTANCE, DAY, DAY.plusDays(91), "{}");

    assertThat(requestBodies)
        .extracting(GoogleHealthClientTest::json)
        .containsExactly(
            rollUpBody(DAY, DAY.plusDays(90)), rollUpBody(DAY.plusDays(90), DAY.plusDays(91)));
  }

  @Test
  void followsRollUpPages() {
    String first =
        """
        {"rollupDataPoints":[
          {"civilStartTime":{"date":{"year":2026,"month":12,"day":20}},"steps":{"countSum":"1"}}],
         "nextPageToken":"p2"}
        """;
    String second =
        """
        {"rollupDataPoints":[
          {"civilStartTime":{"date":{"year":2026,"month":12,"day":21}},"steps":{"countSum":"2"}}]}
        """;

    Map<LocalDate, JsonNode> days =
        fetchDaily(DailyMetric.STEPS, DAY, DAY.plusDays(2), first, second);

    assertThat(days).containsOnlyKeys(DAY, DAY.plusDays(1));
    ObjectNode expected = (ObjectNode) rollUpBody(DAY, DAY.plusDays(2));
    assertThat(json(requestBodies.get(0))).isEqualTo(expected);
    assertThat(json(requestBodies.get(1))).isEqualTo(expected.put("pageToken", "p2"));
  }

  @Test
  void listsDailySummariesByDate() {
    String first =
        """
        {"dataPoints":[
          {"dailyRestingHeartRate":{"date":{"year":2026,"month":12,"day":21},"beatsPerMinute":"58"}},
          {"dailyRestingHeartRate":{"beatsPerMinute":"70"}}],
         "nextPageToken":"p2"}
        """;
    String second =
        """
        {"dataPoints":[
          {"dailyRestingHeartRate":{"date":{"year":2026,"month":12,"day":21},"beatsPerMinute":"61"}},
          {"dailyRestingHeartRate":{"date":{"year":2026,"month":12,"day":20},"beatsPerMinute":"60"}}]}
        """;

    Map<LocalDate, JsonNode> days =
        fetchDaily(DailyMetric.RESTING_HEART_RATE, DAY, DAY.plusDays(2), first, second);

    assertThat(days).containsOnlyKeys(DAY, DAY.plusDays(1));
    assertThat(days.get(DAY.plusDays(1)).path("beatsPerMinute").asText()).isEqualTo("58");
    assertThat(methods).containsOnly("GET");
    assertThat(requests.get(0).getPath())
        .isEqualTo("/v4/users/me/dataTypes/daily-resting-heart-rate/dataPoints");
    assertThat(query(requests.get(0)))
        .containsOnly(
            Map.entry(
                "filter",
                "daily_resting_heart_rate.date >= \"2026-12-20\""
                    + " AND daily_resting_heart_rate.date < \"2026-12-22\""));
  }

  @Test
  void skipsListedPointsWithoutTheNumber() {
    String response =
        """
        {"dataPoints":[
          {"dailyVo2Max":{"date":{"year":2026,"month":12,"day":20},"estimated":true}},
          {"dailyVo2Max":{"date":{"year":2026,"month":12,"day":20},"vo2Max":"NaN"}},
          {"dailyVo2Max":{"date":{"year":2026,"month":12,"day":20},"vo2Max":44.5}},
          {"dailyVo2Max":{"date":{"year":2026,"month":12,"day":21}}}]}
        """;

    Map<LocalDate, JsonNode> days = fetchDaily(DailyMetric.VO2_MAX, DAY, DAY.plusDays(2), response);

    assertThat(days).containsOnlyKeys(DAY);
    assertThat(days.get(DAY).path("vo2Max").asDouble()).isEqualTo(44.5);
  }

  @Test
  void rollUpHttpErrorThrows() {
    responseStatus = 403;

    assertThatThrownBy(
            () ->
                fetchDaily(DailyMetric.STEPS, DAY, DAY.plusDays(1), "{\"error\":\"secret-body\"}"))
        .isInstanceOf(GoogleHealthApiException.class)
        .hasMessageContaining("steps")
        .hasMessageContaining("HTTP 403")
        .hasMessageNotContaining("secret-body")
        .hasNoCause();
  }

  private static final String SLEEP =
      """
      {"name":"users/1/dataTypes/sleep/dataPoints/s1",
       "sleep":{"type":"STAGES",
        "interval":{"startTime":"2026-12-19T17:00:00Z","endTime":"2026-12-20T01:30:00Z",
         "endUtcOffset":"19800s","civilEndTime":{"date":{"year":2026,"month":12,"day":20}}},
        "metadata":{"mainSleep":true,"processed":true},
        "summary":{"minutesAsleep":"452","minutesAwake":"58",
         "stagesSummary":[{"type":"AWAKE","minutes":"57","count":"9"},
          {"type":"LIGHT","minutes":"250"},{"type":"DEEP","minutes":"90"},
          {"type":"REM","minutes":112}]}}}
      """;

  private List<ImportedSleep> fetchSleep(String... pages) {
    responses.addAll(List.of(pages));
    return client().fetchSleepSince("t", LocalDateTime.of(2026, 12, 20, 0, 0));
  }

  /** A sleep that ends at 20:00 UTC on the 19th, with {@code extra} added to its interval. */
  private static String sleepEndingLateOnThe19th(String extra) {
    return "{\"sleep\":{\"interval\":{\"startTime\":\"2026-12-19T12:00:00Z\","
        + "\"endTime\":\"2026-12-19T20:00:00Z\""
        + extra
        + "}}}";
  }

  @Test
  void asksForSleepByEndTimeWithoutADataSourceFamily() {
    fetchSleep("{}");

    assertThat(requests).hasSize(1);
    assertThat(requests.get(0).getPath()).isEqualTo("/v4/users/me/dataTypes/sleep/dataPoints");
    assertThat(query(requests.get(0)))
        .containsOnly(Map.entry("filter", "sleep.interval.end_time >= \"2026-12-20T00:00:00Z\""));
  }

  @Test
  void mapsSleep() {
    assertThat(fetchSleep(page(SLEEP)))
        .singleElement()
        .usingRecursiveComparison()
        .isEqualTo(
            ImportedSleep.builder()
                .externalId("users/1/dataTypes/sleep/dataPoints/s1")
                .startedAt(LocalDateTime.of(2026, 12, 19, 17, 0))
                .endedAt(LocalDateTime.of(2026, 12, 20, 1, 30))
                .wakeDate(DAY)
                .minutesAsleep(452)
                .minutesAwake(58)
                .minutesLight(250)
                .minutesDeep(90)
                .minutesRem(112)
                .mainSleep(true)
                .build());
  }

  @Test
  void wakeDateIsTheCivilEndDate() {
    String record =
        sleepEndingLateOnThe19th(
            ",\"endUtcOffset\":\"0s\",\"civilEndTime\":"
                + "{\"date\":{\"year\":2026,\"month\":12,\"day\":20}}");

    assertThat(fetchSleep(page(record)).get(0).getWakeDate()).isEqualTo(DAY);
  }

  @Test
  void wakeDateFallsBackToTheEndShiftedByItsOffset() {
    String ahead = sleepEndingLateOnThe19th(",\"endUtcOffset\":\"19800s\"");
    String behind = ahead.replace("19T20:00", "20T03:00").replace("19800s", "-18000s");

    assertThat(fetchSleep(page(ahead, behind)))
        .extracting(ImportedSleep::getWakeDate)
        .containsExactly(DAY, DAY.minusDays(1));
  }

  @Test
  void wakeDateIsTheUtcDateWithoutCivilTimeOrOffset() {
    String none = sleepEndingLateOnThe19th("");
    String unreadable = sleepEndingLateOnThe19th(",\"endUtcOffset\":\"soon\"");

    assertThat(fetchSleep(page(none, unreadable)))
        .extracting(ImportedSleep::getWakeDate)
        .containsExactly(DAY.minusDays(1), DAY.minusDays(1));
  }

  @Test
  void classicSleepHasNoStageMinutes() {
    String record =
        SLEEP
            .replace("\"STAGES\"", "\"CLASSIC\"")
            .replace("\"LIGHT\"", "\"ASLEEP\"")
            .replace("\"DEEP\"", "\"RESTLESS\"")
            .replace("\"REM\"", "\"RESTLESS\"");

    ImportedSleep sleep = fetchSleep(page(record)).get(0);

    assertThat(sleep.getMinutesLight()).isNull();
    assertThat(sleep.getMinutesDeep()).isNull();
    assertThat(sleep.getMinutesRem()).isNull();
    assertThat(sleep.getMinutesAsleep()).isEqualTo(452);
  }

  @Test
  void sleepWithoutSummaryOrMetadataHasNullMinutesAndIsNotMain() {
    ImportedSleep sleep = fetchSleep(page(sleepEndingLateOnThe19th(""))).get(0);

    assertThat(sleep.getMinutesAsleep()).isNull();
    assertThat(sleep.getMinutesAwake()).isNull();
    assertThat(sleep.getMinutesLight()).isNull();
    assertThat(sleep.isMainSleep()).isFalse();
  }

  @Test
  void sleepWithoutNameGetsStableId() {
    assertThat(fetchSleep(page(sleepEndingLateOnThe19th(""))).get(0).getExternalId())
        .isEqualTo("google-health-sleep:2026-12-19T12:00");
  }

  @Test
  void skipsSleepWithoutStartOrEnd() {
    String noStart = "{\"sleep\":{\"interval\":{\"endTime\":\"2026-12-20T01:00:00Z\"}}}";
    String noEnd = "{\"sleep\":{\"interval\":{\"startTime\":\"2026-12-20T01:00:00Z\"}}}";

    assertThat(fetchSleep(page(noStart, noEnd, SLEEP)))
        .extracting(ImportedSleep::getExternalId)
        .containsExactly("users/1/dataTypes/sleep/dataPoints/s1");
  }
}
