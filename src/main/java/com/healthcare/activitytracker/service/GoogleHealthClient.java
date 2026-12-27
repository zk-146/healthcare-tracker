package com.healthcare.activitytracker.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.GoogleHealthApiException;
import com.healthcare.activitytracker.model.integration.DailyMetric;
import com.healthcare.activitytracker.model.integration.ImportedSleep;
import com.healthcare.activitytracker.model.integration.ImportedWorkout;
import com.healthcare.activitytracker.util.RestClientFactory;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * REST client for the <a href="https://developers.google.com/health">Google Health API</a> (v4).
 * This class and {@link DailyMetric} describe the requests and response envelopes. {@link
 * #fetchDaily} returns Google's value nodes as they are, so {@link GoogleHealthDailySyncer} also
 * knows their field names. Workouts and sleeps leave here as provider-neutral {@link
 * ImportedWorkout}s and {@link ImportedSleep}s.
 *
 * <p>A field that is missing or unreadable becomes null. A request that fails, or a response that
 * is not a JSON object, throws {@link GoogleHealthApiException}.
 */
@Service
public class GoogleHealthClient {

  private static final Logger log = LoggerFactory.getLogger(GoogleHealthClient.class);

  private static final String DATA_POINTS_PATH = "/v4/users/me/dataTypes/{dataType}/dataPoints";
  private static final int CONNECT_TIMEOUT_MS = 5_000;
  private static final int READ_TIMEOUT_MS = 30_000;
  private static final int MAX_PAGES = 200;

  private final ObjectMapper objectMapper;
  private final RestClient restClient;

  public GoogleHealthClient(GoogleHealthProperties properties, ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
    this.restClient =
        RestClientFactory.withTimeouts(
            properties.getApiBaseUrl(), CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
  }

  /**
   * Fetches workouts that started on or after the day before {@code since}. The extra day covers
   * users behind UTC, because the API filters on their local ("civil") time; the caller must
   * therefore tolerate workouts it has already seen.
   *
   * @param accessToken a valid OAuth access token
   * @param since lower bound on workout start time
   * @return the imported workouts (empty if none)
   * @throws GoogleHealthApiException if the workouts could not be read
   */
  public List<ImportedWorkout> fetchWorkoutsSince(String accessToken, LocalDateTime since) {
    String filter =
        "exercise.interval.civil_start_time >= \"" + since.toLocalDate().minusDays(1) + "\"";

    List<ImportedWorkout> workouts = new ArrayList<>();
    for (JsonNode dataPoint : listDataPoints(accessToken, "exercise", filter)) {
      ImportedWorkout workout = toWorkout(dataPoint);
      if (workout != null) {
        workouts.add(workout);
      }
    }
    return workouts;
  }

  /**
   * Fetches the sleeps that ended at or after {@code since}. Sleeps without a readable start and
   * end are left out.
   *
   * @param accessToken a valid OAuth access token
   * @param since lower bound on sleep end time, in UTC
   * @throws GoogleHealthApiException if the sleeps could not be read
   */
  public List<ImportedSleep> fetchSleepSince(String accessToken, LocalDateTime since) {
    // No dataSourceFamily: Google rejects requests for sleep that set one.
    String filter = "sleep.interval.end_time >= \"" + since.toInstant(ZoneOffset.UTC) + "\"";

    List<ImportedSleep> sleeps = new ArrayList<>();
    for (JsonNode dataPoint : listDataPoints(accessToken, "sleep", filter)) {
      ImportedSleep sleep = toSleep(dataPoint);
      if (sleep != null) {
        sleeps.add(sleep);
      }
    }
    return sleeps;
  }

  /**
   * Fetches one metric for the days in {@code [from, toExclusive)}, in the user's local dates.
   *
   * @param accessToken a valid OAuth access token
   * @return the value node of each date that has one
   * @throws GoogleHealthApiException if the metric could not be read
   */
  Map<LocalDate, JsonNode> fetchDaily(
      String accessToken, DailyMetric metric, LocalDate from, LocalDate toExclusive) {
    return metric.isRolledUp()
        ? rollUpDaily(accessToken, metric, from, toExclusive)
        : listDaily(accessToken, metric, from, toExclusive);
  }

  private Map<LocalDate, JsonNode> rollUpDaily(
      String accessToken, DailyMetric metric, LocalDate from, LocalDate toExclusive) {
    Map<LocalDate, JsonNode> days = new LinkedHashMap<>();
    for (LocalDate start = from;
        start.isBefore(toExclusive);
        start = start.plusDays(metric.getMaxRollUpDays())) {
      LocalDate end = start.plusDays(metric.getMaxRollUpDays());
      if (end.isAfter(toExclusive)) {
        end = toExclusive;
      }
      for (JsonNode point : rollUp(accessToken, metric.getDataType(), start, end)) {
        putDay(days, point.path("civilStartTime").path("date"), point.path(metric.getValueField()));
      }
    }
    return days;
  }

  private Map<LocalDate, JsonNode> listDaily(
      String accessToken, DailyMetric metric, LocalDate from, LocalDate toExclusive) {
    String field = metric.getDataType().replace('-', '_') + ".date";
    String filter = field + " >= \"" + from + "\" AND " + field + " < \"" + toExclusive + "\"";

    Map<LocalDate, JsonNode> days = new LinkedHashMap<>();
    for (JsonNode point : listDataPoints(accessToken, metric.getDataType(), filter)) {
      JsonNode value = point.path(metric.getValueField());
      // Another source's point for the same date may be the one with the number.
      if (doubleOrNull(value.path(metric.getNumberField())) != null) {
        putDay(days, value.path("date"), value);
      }
    }
    return days;
  }

  /** Several sources can each report the same date; the first one put wins. */
  private static void putDay(Map<LocalDate, JsonNode> days, JsonNode date, JsonNode value) {
    LocalDate day = parseDate(date);
    if (day != null && value.isObject()) {
      days.putIfAbsent(day, value);
    }
  }

  /**
   * Lists every data point of one type that matches {@code filter}, following all result pages.
   *
   * @param accessToken a valid OAuth access token
   * @param dataType the data type as it appears in the URL, e.g. {@code exercise}
   * @param filter an AIP-160 filter expression
   * @throws GoogleHealthApiException if any page could not be read
   */
  List<JsonNode> listDataPoints(String accessToken, String dataType, String filter) {
    return allPages(
        dataType,
        "dataPoints",
        pageToken -> {
          // A surplus URI variable is ignored, so pageToken is harmless when the template omits it.
          String uri =
              DATA_POINTS_PATH
                  + "?filter={filter}"
                  + (pageToken.isEmpty() ? "" : "&pageToken={pageToken}");
          return send(
              dataType, accessToken, restClient.get().uri(uri, dataType, filter, pageToken));
        });
  }

  private List<JsonNode> rollUp(
      String accessToken, String dataType, LocalDate from, LocalDate toExclusive) {
    ObjectNode request = objectMapper.createObjectNode();
    ObjectNode range = request.putObject("range");
    putCivilDate(range.putObject("start"), from);
    putCivilDate(range.putObject("end"), toExclusive);
    request.put("windowSizeDays", 1);

    return allPages(
        dataType,
        "rollupDataPoints",
        pageToken -> {
          if (!pageToken.isEmpty()) {
            request.put("pageToken", pageToken);
          }
          return send(
              dataType,
              accessToken,
              restClient
                  .post()
                  .uri(DATA_POINTS_PATH + ":dailyRollUp", dataType)
                  .contentType(MediaType.APPLICATION_JSON)
                  .body(request.toString()));
        });
  }

  private static void putCivilDate(ObjectNode civilDateTime, LocalDate date) {
    civilDateTime
        .putObject("date")
        .put("year", date.getYear())
        .put("month", date.getMonthValue())
        .put("day", date.getDayOfMonth());
  }

  /**
   * Collects the {@code arrayField} of every page, asking {@code fetchPage} for one page per token.
   * The first token is empty.
   */
  private List<JsonNode> allPages(
      String dataType, String arrayField, Function<String, JsonNode> fetchPage) {
    List<JsonNode> items = new ArrayList<>();
    String pageToken = "";
    for (int page = 0; page < MAX_PAGES; page++) {
      JsonNode response = fetchPage.apply(pageToken);
      response.path(arrayField).forEach(items::add);
      pageToken = response.path("nextPageToken").asText("");
      if (pageToken.isEmpty()) {
        return items;
      }
    }
    throw new GoogleHealthApiException(
        "Google Health " + dataType + " listing did not end after " + MAX_PAGES + " pages");
  }

  private JsonNode send(
      String dataType, String accessToken, RestClient.RequestHeadersSpec<?> spec) {
    String request = "Google Health " + dataType + " request";
    String body;
    try {
      body = spec.header("Authorization", "Bearer " + accessToken).retrieve().body(String.class);
    } catch (RestClientResponseException e) {
      throw new GoogleHealthApiException(
          request + " failed with HTTP " + e.getStatusCode().value());
    } catch (RestClientException e) {
      Throwable failure = e.getCause() != null ? e.getCause() : e;
      throw new GoogleHealthApiException(
          request + " failed in transport: " + failure.getClass().getSimpleName());
    }

    JsonNode response = null;
    try {
      response = body == null ? null : objectMapper.readTree(body);
    } catch (JsonProcessingException e) {
      // Reported below; the parser's message quotes the body, so it is dropped.
    }
    if (response == null || !response.isObject()) {
      throw new GoogleHealthApiException(request + " returned an unreadable response");
    }
    return response;
  }

  private ImportedWorkout toWorkout(JsonNode dataPoint) {
    JsonNode exercise = dataPoint.path("exercise");
    LocalDateTime startedAt = parseTime(exercise.path("interval").path("startTime"));
    if (startedAt == null) {
      log.warn("Skipping a Google Health exercise record without a readable start time");
      return null;
    }
    LocalDateTime endedAt = parseTime(exercise.path("interval").path("endTime"));
    JsonNode metrics = exercise.path("metricsSummary");

    // Imports de-duplicate on the id, so a record without a name still needs a repeatable one.
    String externalId = dataPoint.path("name").asText("");
    if (externalId.isEmpty()) {
      externalId = "google-health:" + startedAt;
    }

    Double distanceMillimeters = doubleOrNull(metrics.path("distanceMillimeters"));

    return ImportedWorkout.builder()
        .externalId(externalId)
        .rawType(exercise.path("exerciseType").asText(null))
        .startedAt(startedAt)
        .endedAt(endedAt)
        .durationMinutes(
            endedAt == null ? null : (int) Duration.between(startedAt, endedAt).toMinutes())
        .distanceKm(distanceMillimeters == null ? null : distanceMillimeters / 1_000_000.0)
        .caloriesBurned(doubleOrNull(metrics.path("caloriesKcal")))
        .heartRateAvg(intOrNull(metrics.path("averageHeartRateBeatsPerMinute")))
        .steps(intOrNull(metrics.path("steps")))
        .build();
  }

  private ImportedSleep toSleep(JsonNode dataPoint) {
    JsonNode sleep = dataPoint.path("sleep");
    JsonNode interval = sleep.path("interval");
    LocalDateTime startedAt = parseTime(interval.path("startTime"));
    LocalDateTime endedAt = parseTime(interval.path("endTime"));
    if (startedAt == null || endedAt == null) {
      log.warn("Skipping a Google Health sleep record without a readable start and end time");
      return null;
    }
    String externalId = dataPoint.path("name").asText("");
    if (externalId.isEmpty()) {
      externalId = "google-health-sleep:" + startedAt;
    }
    JsonNode summary = sleep.path("summary");

    return ImportedSleep.builder()
        .externalId(externalId)
        .startedAt(startedAt)
        .endedAt(endedAt)
        .wakeDate(wakeDate(interval, endedAt))
        .minutesAsleep(intOrNull(summary.path("minutesAsleep")))
        .minutesAwake(intOrNull(summary.path("minutesAwake")))
        .minutesLight(stageMinutes(summary, "LIGHT"))
        .minutesDeep(stageMinutes(summary, "DEEP"))
        .minutesRem(stageMinutes(summary, "REM"))
        .mainSleep(sleep.path("metadata").path("mainSleep").asBoolean(false))
        .build();
  }

  /** The user's local date at the end of a sleep, or the UTC date if Google gives no local time. */
  private static LocalDate wakeDate(JsonNode interval, LocalDateTime endedAt) {
    LocalDate civilDate = parseDate(interval.path("civilEndTime").path("date"));
    return civilDate != null
        ? civilDate
        : endedAt.plus(parseOffset(interval.path("endUtcOffset"))).toLocalDate();
  }

  /** Reads a duration such as {@code "19800s"}, or zero if absent or unreadable. */
  private static Duration parseOffset(JsonNode value) {
    try {
      return Duration.parse("PT" + value.asText(""));
    } catch (DateTimeParseException e) {
      return Duration.ZERO;
    }
  }

  /** The total minutes of one sleep stage, or null if the summary does not list it. */
  private static Integer stageMinutes(JsonNode summary, String type) {
    for (JsonNode stage : summary.path("stagesSummary")) {
      if (type.equals(stage.path("type").asText())) {
        return intOrNull(stage.path("minutes"));
      }
    }
    return null;
  }

  /** Reads an RFC 3339 timestamp as UTC, or null if absent or unreadable. */
  private static LocalDateTime parseTime(JsonNode value) {
    try {
      return OffsetDateTime.parse(value.asText(""))
          .withOffsetSameInstant(ZoneOffset.UTC)
          .toLocalDateTime();
    } catch (DateTimeParseException e) {
      return null;
    }
  }

  /** Reads a {@code google.type.Date} object, or null if absent or not a full date. */
  private static LocalDate parseDate(JsonNode date) {
    int year = date.path("year").asInt();
    if (year < 1) {
      return null;
    }
    try {
      return LocalDate.of(year, date.path("month").asInt(), date.path("day").asInt());
    } catch (DateTimeException e) {
      return null;
    }
  }

  /** Google sends int64 values as JSON strings, so both strings and numbers are accepted. */
  static Double doubleOrNull(JsonNode value) {
    Double number = null;
    if (value.isNumber()) {
      number = value.asDouble();
    } else if (value.isTextual()) {
      try {
        number = Double.valueOf(value.asText());
      } catch (NumberFormatException e) {
        return null;
      }
    }
    // NaN and Infinity are not measurements, and would turn into 0 or a huge int.
    return number == null || !Double.isFinite(number) ? null : number;
  }

  static Integer intOrNull(JsonNode value) {
    Double number = doubleOrNull(value);
    return number == null ? null : number.intValue();
  }
}
