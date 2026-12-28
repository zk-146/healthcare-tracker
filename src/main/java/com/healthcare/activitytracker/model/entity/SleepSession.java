package com.healthcare.activitytracker.model.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.*;

/**
 * One sleep, night or nap. Times are UTC; {@code wakeDate} is the user's local date when it ended.
 * A null number of minutes means no data, never zero.
 */
@Entity
@Table(
    name = "sleep_sessions",
    uniqueConstraints = {
      @UniqueConstraint(
          name = "uk_sleep_sessions_user_external_id",
          columnNames = {"user_id", "external_id"})
    },
    indexes = {
      @Index(name = "idx_sleep_sessions_user_wake_date", columnList = "user_id, wake_date")
    })
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SleepSession {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "user_id", nullable = false)
  private User user;

  /** The source record's id, which makes reading the same sleep again an update. */
  @Column(name = "external_id", nullable = false)
  private String externalId;

  @Column(name = "started_at", nullable = false)
  private LocalDateTime startedAt;

  @Column(name = "ended_at", nullable = false)
  private LocalDateTime endedAt;

  @Column(name = "wake_date", nullable = false)
  private LocalDate wakeDate;

  @Column(name = "minutes_asleep")
  private Integer minutesAsleep;

  @Column(name = "minutes_awake")
  private Integer minutesAwake;

  @Column(name = "minutes_light")
  private Integer minutesLight;

  @Column(name = "minutes_deep")
  private Integer minutesDeep;

  @Column(name = "minutes_rem")
  private Integer minutesRem;

  @Column(name = "main_sleep", nullable = false)
  private boolean mainSleep;
}
