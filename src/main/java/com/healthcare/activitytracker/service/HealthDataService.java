package com.healthcare.activitytracker.service;

import com.healthcare.activitytracker.model.dto.DailyHealthResponse;
import com.healthcare.activitytracker.model.dto.SleepResponse;
import com.healthcare.activitytracker.model.entity.DailyHealthMetrics;
import com.healthcare.activitytracker.model.entity.SleepSession;
import com.healthcare.activitytracker.repository.DailyHealthMetricsRepository;
import com.healthcare.activitytracker.repository.SleepSessionRepository;
import com.healthcare.activitytracker.validation.DateRanges;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of the health data imported from the user's device. */
@Service
public class HealthDataService {

  @Value("${app.summary.max-range-days:365}")
  private int maxRangeDays;

  private final DailyHealthMetricsRepository dailyHealthMetricsRepository;
  private final SleepSessionRepository sleepSessionRepository;

  public HealthDataService(
      DailyHealthMetricsRepository dailyHealthMetricsRepository,
      SleepSessionRepository sleepSessionRepository) {
    this.dailyHealthMetricsRepository = dailyHealthMetricsRepository;
    this.sleepSessionRepository = sleepSessionRepository;
  }

  /**
   * Returns the user's daily numbers from {@code from} to {@code to} inclusive, oldest first. Days
   * without any data have no entry.
   *
   * @throws IllegalArgumentException if {@code from} is after {@code to}, or the range exceeds
   *     {@code app.summary.max-range-days}
   */
  @Transactional(readOnly = true)
  public List<DailyHealthResponse> getDaily(UUID userId, LocalDate from, LocalDate to) {
    DateRanges.requireValid(from, to, maxRangeDays);
    return dailyHealthMetricsRepository
        .findByUserIdAndDateBetweenOrderByDateAsc(userId, from, to)
        .stream()
        .map(this::toResponse)
        .toList();
  }

  /**
   * Returns the user's sleeps with a wake date from {@code from} to {@code to} inclusive, by wake
   * date and then start.
   *
   * @throws IllegalArgumentException if {@code from} is after {@code to}, or the range exceeds
   *     {@code app.summary.max-range-days}
   */
  @Transactional(readOnly = true)
  public List<SleepResponse> getSleep(UUID userId, LocalDate from, LocalDate to) {
    DateRanges.requireValid(from, to, maxRangeDays);
    return sleepSessionRepository
        .findByUserIdAndWakeDateBetweenOrderByWakeDateAscStartedAtAsc(userId, from, to)
        .stream()
        .map(this::toResponse)
        .toList();
  }

  private SleepResponse toResponse(SleepSession sleep) {
    return SleepResponse.builder()
        .startedAt(sleep.getStartedAt())
        .endedAt(sleep.getEndedAt())
        .wakeDate(sleep.getWakeDate())
        .minutesAsleep(sleep.getMinutesAsleep())
        .minutesAwake(sleep.getMinutesAwake())
        .minutesLight(sleep.getMinutesLight())
        .minutesDeep(sleep.getMinutesDeep())
        .minutesRem(sleep.getMinutesRem())
        .mainSleep(sleep.isMainSleep())
        .build();
  }

  private DailyHealthResponse toResponse(DailyHealthMetrics day) {
    return DailyHealthResponse.builder()
        .date(day.getDate())
        .steps(day.getSteps())
        .distanceKm(day.getDistanceKm())
        .caloriesKcal(day.getCaloriesKcal())
        .restingHeartRate(day.getRestingHeartRate())
        .heartRateAvg(day.getHeartRateAvg())
        .heartRateMin(day.getHeartRateMin())
        .heartRateMax(day.getHeartRateMax())
        .hrvMs(day.getHrvMs())
        .oxygenSaturationPct(day.getOxygenSaturationPct())
        .respiratoryRate(day.getRespiratoryRate())
        .sleepTemperatureC(day.getSleepTemperatureC())
        .vo2Max(day.getVo2Max())
        .build();
  }
}
