package com.healthcare.activitytracker.service;

import static com.healthcare.activitytracker.service.GoogleHealthClient.doubleOrNull;
import static com.healthcare.activitytracker.service.GoogleHealthClient.intOrNull;

import com.fasterxml.jackson.databind.JsonNode;
import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.GoogleHealthApiException;
import com.healthcare.activitytracker.model.entity.DailyHealthMetrics;
import com.healthcare.activitytracker.model.entity.GoogleHealthConnection;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.model.integration.DailyMetric;
import com.healthcare.activitytracker.repository.DailyHealthMetricsRepository;
import com.healthcare.activitytracker.repository.projection.NewestMetricDates;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Copies a user's daily health numbers from Google Health into one row per day. */
@Service
public class GoogleHealthDailySyncer {

  private static final Logger log = LoggerFactory.getLogger(GoogleHealthDailySyncer.class);

  private final GoogleHealthClient client;
  private final DailyHealthMetricsRepository repository;
  private final GoogleHealthProperties properties;
  private final Clock clock;

  public GoogleHealthDailySyncer(
      GoogleHealthClient client,
      DailyHealthMetricsRepository repository,
      GoogleHealthProperties properties,
      Clock clock) {
    this.client = client;
    this.repository = repository;
    this.properties = properties;
    this.clock = clock;
  }

  /**
   * Reads every {@link DailyMetric} and merges it into the stored rows. Each metric starts {@code
   * resyncDays} before the newest day that has it, or goes back {@code initialBackfillDays} if none
   * does, so one that failed earlier is still backfilled.
   *
   * <p>A metric that Google refuses or that fails is skipped, and a value Google does not report
   * never clears a stored one.
   */
  public void sync(GoogleHealthConnection connection, String accessToken) {
    User user = connection.getUser();
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    NewestMetricDates newest = repository.findNewestMetricDates(user.getId());
    Map<DailyMetric, LocalDate> starts = new EnumMap<>(DailyMetric.class);
    for (DailyMetric metric : DailyMetric.values()) {
      starts.put(metric, startDate(newestDay(newest, metric), today));
    }
    LocalDate earliestStart = Collections.min(starts.values());
    // Dates are the user's local ones, and users ahead of UTC are already on tomorrow.
    LocalDate toExclusive = today.plusDays(2);

    Map<LocalDate, DailyHealthMetrics> rows =
        repository
            .findByUserIdAndDateBetweenOrderByDateAsc(
                user.getId(), earliestStart, toExclusive.minusDays(1))
            .stream()
            .collect(
                Collectors.toMap(
                    DailyHealthMetrics::getDate,
                    row -> row,
                    (first, second) -> first,
                    LinkedHashMap::new));

    for (DailyMetric metric : DailyMetric.values()) {
      Map<LocalDate, JsonNode> days;
      try {
        days = client.fetchDaily(accessToken, metric, starts.get(metric), toExclusive);
      } catch (GoogleHealthApiException e) {
        // The message names the data type and the status, never any health data.
        log.warn("Skipping a daily metric: {}", e.getMessage());
        continue;
      }
      days.forEach(
          (date, value) -> {
            DailyHealthMetrics row = rows.get(date);
            if (row == null) {
              row = DailyHealthMetrics.builder().user(user).date(date).build();
            }
            if (apply(row, metric, value)) {
              rows.put(date, row);
            }
          });
    }

    repository.saveAll(rows.values());
  }

  private LocalDate startDate(LocalDate newestDay, LocalDate today) {
    if (newestDay == null) {
      return today.minusDays(properties.getInitialBackfillDays());
    }
    // A row for tomorrow, from a user ahead of UTC, must not shorten the re-read.
    LocalDate latest = newestDay.isAfter(today) ? today : newestDay;
    return latest.minusDays(properties.getResyncDays());
  }

  private static LocalDate newestDay(NewestMetricDates newest, DailyMetric metric) {
    return switch (metric) {
      case STEPS -> newest.getSteps();
      case DISTANCE -> newest.getDistanceKm();
      case TOTAL_CALORIES -> newest.getCaloriesKcal();
      case HEART_RATE -> newest.getHeartRateAvg();
      case RESTING_HEART_RATE -> newest.getRestingHeartRate();
      case HEART_RATE_VARIABILITY -> newest.getHrvMs();
      case OXYGEN_SATURATION -> newest.getOxygenSaturationPct();
      case RESPIRATORY_RATE -> newest.getRespiratoryRate();
      case SLEEP_TEMPERATURE -> newest.getSleepTemperatureC();
      case VO2_MAX -> newest.getVo2Max();
    };
  }

  /**
   * Copies the numbers present in {@code value} onto {@code row}; false if there were none. Heart
   * rate joins its three with {@code |}, not {@code ||}, so that each one is copied.
   */
  private static boolean apply(DailyHealthMetrics row, DailyMetric metric, JsonNode value) {
    return switch (metric) {
      case STEPS -> set(intOrNull(value.path("countSum")), row::setSteps);
      case DISTANCE -> {
        Double millimeters = doubleOrNull(value.path("millimetersSum"));
        yield set(millimeters == null ? null : millimeters / 1_000_000.0, row::setDistanceKm);
      }
      case TOTAL_CALORIES -> set(doubleOrNull(value.path("kcalSum")), row::setCaloriesKcal);
      case HEART_RATE ->
          set(doubleOrNull(value.path("beatsPerMinuteAvg")), row::setHeartRateAvg)
              | set(doubleOrNull(value.path("beatsPerMinuteMin")), row::setHeartRateMin)
              | set(doubleOrNull(value.path("beatsPerMinuteMax")), row::setHeartRateMax);
      case RESTING_HEART_RATE ->
          set(intOrNull(value.path(metric.getNumberField())), row::setRestingHeartRate);
      case HEART_RATE_VARIABILITY ->
          set(doubleOrNull(value.path(metric.getNumberField())), row::setHrvMs);
      case OXYGEN_SATURATION ->
          set(doubleOrNull(value.path(metric.getNumberField())), row::setOxygenSaturationPct);
      case RESPIRATORY_RATE ->
          set(doubleOrNull(value.path(metric.getNumberField())), row::setRespiratoryRate);
      case SLEEP_TEMPERATURE ->
          set(doubleOrNull(value.path(metric.getNumberField())), row::setSleepTemperatureC);
      case VO2_MAX -> set(doubleOrNull(value.path(metric.getNumberField())), row::setVo2Max);
    };
  }

  private static <T> boolean set(T number, Consumer<T> setter) {
    if (number == null) {
      return false;
    }
    setter.accept(number);
    return true;
  }
}
