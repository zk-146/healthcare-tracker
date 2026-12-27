package com.healthcare.activitytracker.model.integration;

/** The Google Health data types that make up a user's daily numbers. */
public enum DailyMetric {
  STEPS("steps", "steps", 90),
  DISTANCE("distance", "distance", 90),
  TOTAL_CALORIES("total-calories", "totalCalories", 14),
  HEART_RATE("heart-rate", "heartRate", 14),
  RESTING_HEART_RATE("daily-resting-heart-rate", "dailyRestingHeartRate", "beatsPerMinute"),
  HEART_RATE_VARIABILITY(
      "daily-heart-rate-variability",
      "dailyHeartRateVariability",
      "averageHeartRateVariabilityMilliseconds"),
  OXYGEN_SATURATION("daily-oxygen-saturation", "dailyOxygenSaturation", "averagePercentage"),
  RESPIRATORY_RATE("daily-respiratory-rate", "dailyRespiratoryRate", "breathsPerMinute"),
  SLEEP_TEMPERATURE(
      "daily-sleep-temperature-derivations",
      "dailySleepTemperatureDerivations",
      "nightlyTemperatureCelsius"),
  VO2_MAX("daily-vo2-max", "dailyVo2Max", "vo2Max");

  private final String dataType;
  private final String valueField;
  private final String numberField;
  private final int maxRollUpDays;

  /** A daily summary, which Google already keys by date and is read by listing. */
  DailyMetric(String dataType, String valueField, String numberField) {
    this.dataType = dataType;
    this.valueField = valueField;
    this.numberField = numberField;
    this.maxRollUpDays = 0;
  }

  /** A measurement that Google adds up per day, at most {@code maxRollUpDays} days a request. */
  DailyMetric(String dataType, String valueField, int maxRollUpDays) {
    this.dataType = dataType;
    this.valueField = valueField;
    this.numberField = null;
    this.maxRollUpDays = maxRollUpDays;
  }

  /** The data type as it appears in the URL. */
  public String getDataType() {
    return dataType;
  }

  /** The field of a data point that holds the value. */
  public String getValueField() {
    return valueField;
  }

  /** The field of a listed value that holds its number; null for rolled-up metrics. */
  public String getNumberField() {
    return numberField;
  }

  public boolean isRolledUp() {
    return maxRollUpDays > 0;
  }

  public int getMaxRollUpDays() {
    return maxRollUpDays;
  }
}
