package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.healthcare.activitytracker.model.enums.ActivityType;
import org.junit.jupiter.api.Test;

class ActivityTypeMapperTest {

  private final ActivityTypeMapper mapper = new ActivityTypeMapper();

  @Test
  void mapsKnownTypesCaseInsensitively() {
    assertThat(mapper.map("RUN")).isEqualTo(ActivityType.RUNNING);
    assertThat(mapper.map("run")).isEqualTo(ActivityType.RUNNING);
    assertThat(mapper.map(" Walk ")).isEqualTo(ActivityType.WALKING);
    assertThat(mapper.map("BIKE")).isEqualTo(ActivityType.CYCLING);
    assertThat(mapper.map("weights")).isEqualTo(ActivityType.STRENGTH_TRAINING);
  }

  @Test
  void mapsGoogleHealthExerciseTypes() {
    assertMapsTo(
        ActivityType.CYCLING, "BIKING", "STATIONARY_BIKE", "OUTDOOR_BIKE", "MOUNTAIN_BIKE");
    assertMapsTo(ActivityType.WALKING, "HIKING", "TREADMILL_WALK", "INCLINE_WALK", "POWER_WALKING");
    assertMapsTo(ActivityType.RUNNING, "TRAIL_RUN", "TRACK_RUN", "INCLINE_RUN");
    assertMapsTo(ActivityType.SWIMMING, "SWIMMING_POOL", "SWIMMING_OPEN_WATER");
    assertMapsTo(
        ActivityType.STRENGTH_TRAINING,
        "FREE_WEIGHTS",
        "WEIGHT_MACHINES",
        "POWERLIFTING",
        "FUNCTIONAL_STRENGTH_TRAINING");
    assertMapsTo(ActivityType.YOGA, "YOGA_HATHA", "YOGA_VINYASA", "YOGA_YIN");
    assertMapsTo(ActivityType.OTHER, "KABADDI");
  }

  private void assertMapsTo(ActivityType expected, String... rawTypes) {
    for (String rawType : rawTypes) {
      assertThat(mapper.map(rawType)).as(rawType).isEqualTo(expected);
    }
  }

  @Test
  void unknownTypeFallsBackToOther() {
    assertThat(mapper.map("KITESURFING")).isEqualTo(ActivityType.OTHER);
  }

  @Test
  void nullOrBlankFallsBackToOther() {
    assertThat(mapper.map(null)).isEqualTo(ActivityType.OTHER);
    assertThat(mapper.map("")).isEqualTo(ActivityType.OTHER);
    assertThat(mapper.map("   ")).isEqualTo(ActivityType.OTHER);
  }
}
