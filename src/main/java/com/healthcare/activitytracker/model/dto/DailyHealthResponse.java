package com.healthcare.activitytracker.model.dto;

import java.time.LocalDate;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One day of health numbers. A null number means no data and is serialised as null. */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class DailyHealthResponse {

  private LocalDate date;
  private Integer steps;
  private Double distanceKm;
  private Double caloriesKcal;
  private Integer restingHeartRate;
  private Double heartRateAvg;
  private Double heartRateMin;
  private Double heartRateMax;
  private Double hrvMs;
  private Double oxygenSaturationPct;
  private Double respiratoryRate;
  private Double sleepTemperatureC;
  private Double vo2Max;
}
