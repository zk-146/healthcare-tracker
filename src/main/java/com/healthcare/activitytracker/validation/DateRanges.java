package com.healthcare.activitytracker.validation;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Rules for a {@code from}/{@code to} query range. */
public final class DateRanges {

  private DateRanges() {}

  /**
   * @throws IllegalArgumentException if {@code from} is after {@code to}, or {@code to} is more
   *     than {@code maxRangeDays} days after {@code from}
   */
  public static void requireValid(LocalDate from, LocalDate to, int maxRangeDays) {
    long rangeDays = ChronoUnit.DAYS.between(from, to);
    if (rangeDays < 0) {
      throw new IllegalArgumentException("'from' date must not be after 'to' date");
    }
    if (rangeDays > maxRangeDays) {
      throw new IllegalArgumentException(
          "Date range cannot exceed " + maxRangeDays + " days (requested " + rangeDays + ")");
    }
  }
}
