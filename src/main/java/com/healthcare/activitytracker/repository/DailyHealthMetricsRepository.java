package com.healthcare.activitytracker.repository;

import com.healthcare.activitytracker.model.entity.DailyHealthMetrics;
import com.healthcare.activitytracker.repository.projection.NewestMetricDates;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface DailyHealthMetricsRepository extends JpaRepository<DailyHealthMetrics, UUID> {

  /** The user's rows with {@code from <= date <= to}, oldest first. */
  List<DailyHealthMetrics> findByUserIdAndDateBetweenOrderByDateAsc(
      UUID userId, LocalDate from, LocalDate to);

  /** For each metric, the user's newest day that has it. */
  @Query(
      """
      SELECT MAX(CASE WHEN m.steps IS NOT NULL THEN m.date END) AS steps,
             MAX(CASE WHEN m.distanceKm IS NOT NULL THEN m.date END) AS distanceKm,
             MAX(CASE WHEN m.caloriesKcal IS NOT NULL THEN m.date END) AS caloriesKcal,
             MAX(CASE WHEN m.heartRateAvg IS NOT NULL THEN m.date END) AS heartRateAvg,
             MAX(CASE WHEN m.restingHeartRate IS NOT NULL THEN m.date END) AS restingHeartRate,
             MAX(CASE WHEN m.hrvMs IS NOT NULL THEN m.date END) AS hrvMs,
             MAX(CASE WHEN m.oxygenSaturationPct IS NOT NULL THEN m.date END)
                 AS oxygenSaturationPct,
             MAX(CASE WHEN m.respiratoryRate IS NOT NULL THEN m.date END) AS respiratoryRate,
             MAX(CASE WHEN m.sleepTemperatureC IS NOT NULL THEN m.date END) AS sleepTemperatureC,
             MAX(CASE WHEN m.vo2Max IS NOT NULL THEN m.date END) AS vo2Max
      FROM DailyHealthMetrics m
      WHERE m.user.id = :userId
      """)
  NewestMetricDates findNewestMetricDates(@Param("userId") UUID userId);

  /** Delete all daily metrics for a user (account deletion). */
  @Modifying
  @Query("DELETE FROM DailyHealthMetrics m WHERE m.user.id = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
