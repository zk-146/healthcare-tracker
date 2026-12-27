package com.healthcare.activitytracker.repository.projection;

import java.time.LocalDate;

/**
 * Interface projection for the newest day holding each daily metric, null if none does. Heart rate
 * is marked by its average.
 */
public interface NewestMetricDates {
  LocalDate getSteps();

  LocalDate getDistanceKm();

  LocalDate getCaloriesKcal();

  LocalDate getHeartRateAvg();

  LocalDate getRestingHeartRate();

  LocalDate getHrvMs();

  LocalDate getOxygenSaturationPct();

  LocalDate getRespiratoryRate();

  LocalDate getSleepTemperatureC();

  LocalDate getVo2Max();
}
