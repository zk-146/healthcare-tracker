package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.GoogleHealthApiException;
import com.healthcare.activitytracker.model.entity.DailyHealthMetrics;
import com.healthcare.activitytracker.model.entity.GoogleHealthConnection;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.model.integration.DailyMetric;
import com.healthcare.activitytracker.repository.DailyHealthMetricsRepository;
import com.healthcare.activitytracker.repository.projection.NewestMetricDates;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class GoogleHealthDailySyncerTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);

  @Mock private GoogleHealthClient client;
  @Mock private DailyHealthMetricsRepository repository;
  @Mock private NewestMetricDates newest;

  private final GoogleHealthProperties properties = new GoogleHealthProperties();
  private final User user = User.builder().id(UUID.randomUUID()).email("o@example.com").build();
  private final GoogleHealthConnection connection =
      GoogleHealthConnection.builder()
          .id(UUID.randomUUID())
          .user(user)
          .lastSyncedAt(TODAY.atStartOfDay())
          .build();

  /** What the fake Google holds, what it refuses, and the windows it was asked for. */
  private final Map<DailyMetric, Map<LocalDate, JsonNode>> google =
      new EnumMap<>(DailyMetric.class);

  private final Set<DailyMetric> refused = EnumSet.noneOf(DailyMetric.class);
  private final Map<DailyMetric, List<LocalDate>> windows = new EnumMap<>(DailyMetric.class);
  private final List<DailyHealthMetrics> stored = new ArrayList<>();

  private GoogleHealthDailySyncer syncer;

  @BeforeEach
  void setUp() {
    // Already the 28th in Kolkata, to show that the window follows the UTC date.
    Clock clock = Clock.fixed(Instant.parse("2026-12-27T23:30:00Z"), ZoneId.of("Asia/Kolkata"));
    syncer = new GoogleHealthDailySyncer(client, repository, properties, clock);

    when(client.fetchDaily(any(), any(), any(), any()))
        .thenAnswer(
            call -> {
              DailyMetric metric = call.getArgument(1);
              windows.put(metric, List.of(call.getArgument(2), call.getArgument(3)));
              if (refused.contains(metric)) {
                throw new GoogleHealthApiException("refused");
              }
              return google.getOrDefault(metric, Map.of());
            });
    when(repository.findNewestMetricDates(user.getId())).thenReturn(newest);
    when(repository.findByUserIdAndDateBetweenOrderByDateAsc(any(), any(), any()))
        .thenReturn(stored);
  }

  /** The first day requested for each metric. */
  private Map<DailyMetric, LocalDate> starts() {
    Map<DailyMetric, LocalDate> starts = new EnumMap<>(DailyMetric.class);
    windows.forEach((metric, window) -> starts.put(metric, window.get(0)));
    return starts;
  }

  private void googleHas(DailyMetric metric, LocalDate date, String value) {
    try {
      google.put(metric, Map.of(date, new ObjectMapper().readTree(value)));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private DailyHealthMetrics.DailyHealthMetricsBuilder row(LocalDate date) {
    return DailyHealthMetrics.builder().id(UUID.randomUUID()).user(user).date(date);
  }

  @SuppressWarnings("unchecked")
  private List<DailyHealthMetrics> syncAndCaptureSaved() {
    syncer.sync(connection, "t");
    ArgumentCaptor<Iterable<DailyHealthMetrics>> saved = ArgumentCaptor.forClass(Iterable.class);
    verify(repository).saveAll(saved.capture());
    List<DailyHealthMetrics> rows = new ArrayList<>();
    saved.getValue().forEach(rows::add);
    return rows;
  }

  @Test
  void mapsEveryMetricIntoOneRow() {
    googleHas(DailyMetric.STEPS, TODAY, "{\"countSum\":\"4000\"}");
    googleHas(DailyMetric.DISTANCE, TODAY, "{\"millimetersSum\":\"3500000\"}");
    googleHas(DailyMetric.TOTAL_CALORIES, TODAY, "{\"kcalSum\":2100.5}");
    googleHas(
        DailyMetric.HEART_RATE,
        TODAY,
        "{\"beatsPerMinuteAvg\":72.5,\"beatsPerMinuteMin\":51,\"beatsPerMinuteMax\":160}");
    googleHas(DailyMetric.RESTING_HEART_RATE, TODAY, "{\"beatsPerMinute\":\"58\"}");
    googleHas(
        DailyMetric.HEART_RATE_VARIABILITY,
        TODAY,
        "{\"averageHeartRateVariabilityMilliseconds\":41.5}");
    googleHas(DailyMetric.OXYGEN_SATURATION, TODAY, "{\"averagePercentage\":96.5}");
    googleHas(DailyMetric.RESPIRATORY_RATE, TODAY, "{\"breathsPerMinute\":14.5}");
    googleHas(DailyMetric.SLEEP_TEMPERATURE, TODAY, "{\"nightlyTemperatureCelsius\":33.5}");
    googleHas(DailyMetric.VO2_MAX, TODAY, "{\"vo2Max\":44.5}");

    assertThat(syncAndCaptureSaved())
        .singleElement()
        .usingRecursiveComparison()
        .isEqualTo(
            DailyHealthMetrics.builder()
                .user(user)
                .date(TODAY)
                .steps(4000)
                .distanceKm(3.5)
                .caloriesKcal(2100.5)
                .heartRateAvg(72.5)
                .heartRateMin(51.0)
                .heartRateMax(160.0)
                .restingHeartRate(58)
                .hrvMs(41.5)
                .oxygenSaturationPct(96.5)
                .respiratoryRate(14.5)
                .sleepTemperatureC(33.5)
                .vo2Max(44.5)
                .build());
  }

  @Test
  void firstSyncBackfillsThirtyDays() {
    syncer.sync(connection, "t");

    assertThat(windows).containsOnlyKeys(DailyMetric.values());
    assertThat(windows.values())
        .allSatisfy(w -> assertThat(w.get(0)).isEqualTo(TODAY.minusDays(30)));
  }

  @Test
  void eachMetricRereadsSevenDaysBeforeItsOwnNewestDay() {
    when(newest.getSteps()).thenReturn(TODAY.minusDays(1));
    when(newest.getDistanceKm()).thenReturn(TODAY.minusDays(2));
    when(newest.getCaloriesKcal()).thenReturn(TODAY.minusDays(3));
    when(newest.getHeartRateAvg()).thenReturn(TODAY.minusDays(4));
    when(newest.getRestingHeartRate()).thenReturn(TODAY.minusDays(5));
    when(newest.getHrvMs()).thenReturn(TODAY.minusDays(6));
    when(newest.getOxygenSaturationPct()).thenReturn(TODAY.minusDays(7));
    when(newest.getRespiratoryRate()).thenReturn(TODAY.minusDays(8));
    when(newest.getSleepTemperatureC()).thenReturn(TODAY.minusDays(9));
    when(newest.getVo2Max()).thenReturn(TODAY.minusDays(40));

    syncer.sync(connection, "t");

    assertThat(starts())
        .containsExactly(
            Map.entry(DailyMetric.STEPS, TODAY.minusDays(8)),
            Map.entry(DailyMetric.DISTANCE, TODAY.minusDays(9)),
            Map.entry(DailyMetric.TOTAL_CALORIES, TODAY.minusDays(10)),
            Map.entry(DailyMetric.HEART_RATE, TODAY.minusDays(11)),
            Map.entry(DailyMetric.RESTING_HEART_RATE, TODAY.minusDays(12)),
            Map.entry(DailyMetric.HEART_RATE_VARIABILITY, TODAY.minusDays(13)),
            Map.entry(DailyMetric.OXYGEN_SATURATION, TODAY.minusDays(14)),
            Map.entry(DailyMetric.RESPIRATORY_RATE, TODAY.minusDays(15)),
            Map.entry(DailyMetric.SLEEP_TEMPERATURE, TODAY.minusDays(16)),
            Map.entry(DailyMetric.VO2_MAX, TODAY.minusDays(47)));
    // The stored rows are loaded from the earliest of those starts.
    verify(repository)
        .findByUserIdAndDateBetweenOrderByDateAsc(
            user.getId(), TODAY.minusDays(47), TODAY.plusDays(1));
  }

  @Test
  void metricWithoutHistoryBackfillsThirtyDaysBesideOthers() {
    when(newest.getSteps()).thenReturn(TODAY);

    syncer.sync(connection, "t");

    assertThat(starts())
        .containsEntry(DailyMetric.STEPS, TODAY.minusDays(7))
        .containsEntry(DailyMetric.HEART_RATE_VARIABILITY, TODAY.minusDays(30));
  }

  @Test
  void futureDatedRowDoesNotShortenTheReread() {
    when(newest.getSteps()).thenReturn(TODAY.plusDays(1));

    syncer.sync(connection, "t");

    assertThat(starts()).containsEntry(DailyMetric.STEPS, TODAY.minusDays(7));
  }

  @Test
  void windowFollowsConfiguredDays() {
    properties.setInitialBackfillDays(3);

    syncer.sync(connection, "t");

    assertThat(windows.get(DailyMetric.STEPS).get(0)).isEqualTo(TODAY.minusDays(3));
  }

  @Test
  void requestsThroughUtcTomorrow() {
    syncer.sync(connection, "t");

    assertThat(windows.values()).allSatisfy(w -> assertThat(w.get(1)).isEqualTo(TODAY.plusDays(2)));
  }

  @Test
  void oneFailingMetricDoesNotStopOthers() {
    stored.add(row(TODAY).hrvMs(40.0).build());
    refused.add(DailyMetric.HEART_RATE_VARIABILITY);
    googleHas(DailyMetric.STEPS, TODAY, "{\"countSum\":\"4000\"}");

    assertThat(syncAndCaptureSaved())
        .singleElement()
        .satisfies(
            saved -> {
              assertThat(saved.getSteps()).isEqualTo(4000);
              assertThat(saved.getHrvMs()).isEqualTo(40.0);
            });
  }

  @Test
  void everyMetricFailingDoesNotFailTheSync() {
    refused.addAll(EnumSet.allOf(DailyMetric.class));

    assertThat(syncAndCaptureSaved()).isEmpty();
    assertThat(windows).containsOnlyKeys(DailyMetric.values());
  }

  @Test
  void otherFailuresPropagate() {
    doThrow(new IllegalStateException("boom")).when(client).fetchDaily(any(), any(), any(), any());

    assertThatThrownBy(() -> syncer.sync(connection, "t"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void updatesExistingRow() {
    DailyHealthMetrics existing = row(TODAY).steps(100).build();
    stored.add(existing);
    googleHas(DailyMetric.STEPS, TODAY, "{\"countSum\":\"4000\"}");

    assertThat(syncAndCaptureSaved()).containsExactly(existing);
    assertThat(existing.getSteps()).isEqualTo(4000);
  }

  @Test
  void absentValueKeepsStoredOneAndZeroOverwritesIt() {
    stored.add(row(TODAY).steps(100).heartRateMin(50.0).build());
    googleHas(DailyMetric.STEPS, TODAY, "{\"countSum\":\"0\"}");
    googleHas(DailyMetric.HEART_RATE, TODAY, "{\"beatsPerMinuteAvg\":70}");

    assertThat(syncAndCaptureSaved())
        .singleElement()
        .satisfies(
            saved -> {
              assertThat(saved.getSteps()).isZero();
              assertThat(saved.getHeartRateAvg()).isEqualTo(70.0);
              assertThat(saved.getHeartRateMin()).isEqualTo(50.0);
            });
  }

  @Test
  void dayWithNoValuesCreatesNoRow() {
    googleHas(DailyMetric.STEPS, TODAY, "{}");
    googleHas(DailyMetric.DISTANCE, TODAY, "{\"millimetersSum\":\"NaN\"}");

    assertThat(syncAndCaptureSaved()).isEmpty();
  }
}
