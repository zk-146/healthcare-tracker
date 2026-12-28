package com.healthcare.activitytracker.repository;

import com.healthcare.activitytracker.model.entity.DismissedImport;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface DismissedImportRepository extends JpaRepository<DismissedImport, UUID> {

  boolean existsByUserIdAndExternalId(UUID userId, String externalId);

  /** Delete all dismissals for a user (account deletion). */
  @Modifying
  @Query("DELETE FROM DismissedImport d WHERE d.user.id = :userId")
  int deleteAllByUserId(@Param("userId") UUID userId);
}
