package com.healthcare.activitytracker.model.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** One sleep. Times are UTC. A null number of minutes means no data and is serialised as null. */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class SleepResponse {

  private LocalDateTime startedAt;
  private LocalDateTime endedAt;
  private LocalDate wakeDate;
  private Integer minutesAsleep;
  private Integer minutesAwake;
  private Integer minutesLight;
  private Integer minutesDeep;
  private Integer minutesRem;
  private boolean mainSleep;
}
