package com.healthcare.activitytracker.repository;

import com.healthcare.activitytracker.model.entity.SleepSession;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface SleepSessionRepository extends JpaRepository<SleepSession, UUID> {

  /** The user's sleeps with {@code from <= wakeDate <= to}, by wake date and then start. */
  List<SleepSession> findByUserIdAndWakeDateBetweenOrderByWakeDateAscStartedAtAsc(
      UUID userId, LocalDate from, LocalDate to);

  List<SleepSession> findByUserIdAndExternalIdIn(UUID userId, Collection<String> externalIds);

  /** The wake date of the user's newest stored sleep, or null if none is stored. */
  @Query("SELECT MAX(s.wakeDate) FROM SleepSession s WHERE s.user.id = :userId")
  LocalDate findNewestWakeDate(@Param("userId") UUID userId);

  /** Delete all sleeps for a user (account deletion). */
  @Modifying
  @Query("DELETE FROM SleepSession s WHERE s.user.id = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
