package com.healthcare.activitytracker.repository;

import com.healthcare.activitytracker.model.entity.DailyHealthMetrics;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface DailyHealthMetricsRepository extends JpaRepository<DailyHealthMetrics, UUID> {

  /** The user's rows with {@code from <= date <= to}, oldest first. */
  List<DailyHealthMetrics> findByUserIdAndDateBetweenOrderByDateAsc(
      UUID userId, LocalDate from, LocalDate to);

  /** The user's most recent row, if any. */
  Optional<DailyHealthMetrics> findFirstByUserIdOrderByDateDesc(UUID userId);

  /** Delete all daily metrics for a user (account deletion). */
  @Modifying
  @Query("DELETE FROM DailyHealthMetrics m WHERE m.user.id = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
