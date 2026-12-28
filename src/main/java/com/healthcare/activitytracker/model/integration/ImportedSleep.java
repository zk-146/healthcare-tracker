package com.healthcare.activitytracker.model.integration;

import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Builder;
import lombok.Getter;

/** Provider-neutral representation of one sleep pulled from an external source. */
@Getter
@Builder
public class ImportedSleep {

  /** Stable source record id, used to recognise the sleep when it is read again. */
  private final String externalId;

  /** UTC. */
  private final LocalDateTime startedAt;

  /** UTC. */
  private final LocalDateTime endedAt;

  /** The user's local date when the sleep ended. */
  private final LocalDate wakeDate;

  private final Integer minutesAsleep;
  private final Integer minutesAwake;
  private final Integer minutesLight;
  private final Integer minutesDeep;
  private final Integer minutesRem;
  private final boolean mainSleep;
}
