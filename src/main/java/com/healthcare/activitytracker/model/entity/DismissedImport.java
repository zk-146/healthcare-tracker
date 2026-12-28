package com.healthcare.activitytracker.model.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.*;

/** A synced source record the user deleted; syncs must not import it again. */
@Entity
@Table(
    name = "dismissed_imports",
    uniqueConstraints = {
      @UniqueConstraint(
          name = "uk_dismissed_imports_user_external_id",
          columnNames = {"user_id", "external_id"})
    })
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DismissedImport {

  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "user_id", nullable = false)
  private User user;

  @Column(name = "external_id", nullable = false)
  private String externalId;

  /** UTC. */
  @Column(name = "dismissed_at", nullable = false)
  private LocalDateTime dismissedAt;
}
