package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.healthcare.activitytracker.model.entity.Activity;
import com.healthcare.activitytracker.model.entity.DailyHealthMetrics;
import com.healthcare.activitytracker.model.entity.DeepSeekConnection;
import com.healthcare.activitytracker.model.entity.DismissedImport;
import com.healthcare.activitytracker.model.entity.GoogleHealthConnection;
import com.healthcare.activitytracker.model.entity.OutboxEvent;
import com.healthcare.activitytracker.model.entity.RefreshToken;
import com.healthcare.activitytracker.model.entity.SleepSession;
import com.healthcare.activitytracker.model.entity.StreakMilestone;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.model.enums.ActivitySource;
import com.healthcare.activitytracker.model.enums.ActivityType;
import com.healthcare.activitytracker.model.enums.ConnectionStatus;
import com.healthcare.activitytracker.model.enums.OutboxStatus;
import com.healthcare.activitytracker.repository.OutboxEventRepository;
import com.healthcare.activitytracker.repository.UserRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Account deletion against the real foreign keys. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import(ProfileService.class)
class AccountDeletionPostgresTest {

  private static final LocalDate DAY = LocalDate.of(2026, 3, 10);

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

  @Autowired private ProfileService profileService;
  @Autowired private UserRepository userRepository;
  @Autowired private OutboxEventRepository outboxEventRepository;
  @Autowired private TestEntityManager entityManager;

  @Test
  void deletesAUserWithARowInEveryTableThatReferencesUsers() {
    User user =
        userRepository.save(
            User.builder().email("gone@example.com").passwordHash("hash").fullName("Gone").build());
    UUID userId = user.getId();
    seedEveryTable(user);
    // Read from the database, so a new table that references users fails here until seeded.
    List<String> tables = tablesReferencingUsers();
    assertThat(tables)
        .isNotEmpty()
        .allSatisfy(table -> assertThat(countRows(table, userId)).isPositive());

    profileService.deleteAccount(userId);
    entityManager.flush();
    entityManager.clear();

    assertThat(userRepository.findById(userId)).isEmpty();
    assertThat(tables).allSatisfy(table -> assertThat(countRows(table, userId)).isZero());
  }

  @Test
  void deletesTheUsersOutboxEventsAndKeepsThoseOfOthers() {
    User user =
        userRepository.save(
            User.builder().email("gone@example.com").passwordHash("hash").fullName("Gone").build());
    UUID otherUserId = UUID.randomUUID();
    entityManager.persist(outboxEvent(user.getId(), OutboxStatus.PENDING));
    entityManager.persist(outboxEvent(user.getId(), OutboxStatus.SENT));
    entityManager.persist(outboxEvent(otherUserId, OutboxStatus.PENDING));
    entityManager.flush();

    profileService.deleteAccount(user.getId());
    entityManager.flush();
    entityManager.clear();

    assertThat(outboxEventRepository.findAll())
        .extracting(OutboxEvent::getPartitionKey)
        .containsExactly(otherUserId.toString());
  }

  private static OutboxEvent outboxEvent(UUID userId, OutboxStatus status) {
    return OutboxEvent.builder()
        .eventId(UUID.randomUUID())
        .aggregateId(UUID.randomUUID())
        .partitionKey(userId.toString())
        .topic("activity-events")
        .eventType("ACTIVITY_CREATED")
        .payload("{}")
        .status(status)
        .build();
  }

  private void seedEveryTable(User user) {
    LocalDateTime time = DAY.atTime(7, 0);
    entityManager.persist(
        Activity.builder()
            .user(user)
            .activityType(ActivityType.RUNNING)
            .source(ActivitySource.IOT)
            .startedAt(time)
            .build());
    entityManager.persist(
        RefreshToken.builder().user(user).tokenHash("a".repeat(64)).expiresAt(time).build());
    entityManager.persist(
        StreakMilestone.builder()
            .user(user)
            .milestoneDays(7)
            .achievedAt(time)
            .triggeringActivityId(UUID.randomUUID())
            .build());
    entityManager.persist(
        GoogleHealthConnection.builder()
            .user(user)
            .accessToken("access")
            .refreshToken("refresh")
            .tokenExpiresAt(time)
            .status(ConnectionStatus.CONNECTED)
            .build());
    entityManager.persist(DeepSeekConnection.builder().user(user).apiKeyEncrypted("key").build());
    entityManager.persist(DailyHealthMetrics.builder().user(user).date(DAY).build());
    entityManager.persist(
        SleepSession.builder()
            .user(user)
            .externalId("sleep-1")
            .startedAt(time.minusHours(8))
            .endedAt(time)
            .wakeDate(DAY)
            .build());
    entityManager.persist(
        DismissedImport.builder().user(user).externalId("exercise-1").dismissedAt(time).build());
    entityManager.flush();
    entityManager.clear();
  }

  @SuppressWarnings("unchecked")
  private List<String> tablesReferencingUsers() {
    return entityManager
        .getEntityManager()
        .createNativeQuery(
            "SELECT conrelid::regclass::text FROM pg_constraint "
                + "WHERE contype = 'f' AND confrelid = 'users'::regclass")
        .getResultList();
  }

  private long countRows(String table, UUID userId) {
    return ((Number)
            entityManager
                .getEntityManager()
                .createNativeQuery("SELECT COUNT(*) FROM " + table + " WHERE user_id = ?1")
                .setParameter(1, userId)
                .getSingleResult())
        .longValue();
  }
}
