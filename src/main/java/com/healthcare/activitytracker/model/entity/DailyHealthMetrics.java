package com.healthcare.activitytracker.model.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.util.UUID;
import lombok.*;

/** A user's health numbers for one day. A null number means no data, never zero. */
@Entity
@Table(
    name = "daily_health_metrics",
    uniqueConstraints = {
      @UniqueConstraint(
          name = "uk_daily_health_metrics_user_date",
          columnNames = {"user_id", "metric_date"})
    })
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DailyHealthMetrics {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "user_id", nullable = false)
  private User user;

  @Column(name = "metric_date", nullable = false)
  private LocalDate date;

  @Column(name = "steps")
  private Integer steps;

  @Column(name = "distance_km")
  private Double distanceKm;

  @Column(name = "calories_kcal")
  private Double caloriesKcal;

  @Column(name = "resting_heart_rate")
  private Integer restingHeartRate;

  @Column(name = "heart_rate_avg")
  private Double heartRateAvg;

  @Column(name = "heart_rate_min")
  private Double heartRateMin;

  @Column(name = "heart_rate_max")
  private Double heartRateMax;

  @Column(name = "hrv_ms")
  private Double hrvMs;

  @Column(name = "oxygen_saturation_pct")
  private Double oxygenSaturationPct;

  @Column(name = "respiratory_rate")
  private Double respiratoryRate;

  @Column(name = "sleep_temperature_c")
  private Double sleepTemperatureC;

  @Column(name = "vo2_max")
  private Double vo2Max;
}
