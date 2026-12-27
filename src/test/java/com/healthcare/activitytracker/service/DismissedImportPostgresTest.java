package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.healthcare.activitytracker.model.dto.ActivityRequest;
import com.healthcare.activitytracker.model.entity.Activity;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.model.enums.ActivitySource;
import com.healthcare.activitytracker.model.enums.ActivityType;
import com.healthcare.activitytracker.model.integration.ImportedWorkout;
import com.healthcare.activitytracker.repository.ActivityRepository;
import com.healthcare.activitytracker.repository.DismissedImportRepository;
import com.healthcare.activitytracker.repository.UserRepository;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** A deleted synced workout must not come back when a later sync re-reads it. */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Import({ActivityService.class, ActivityTypeMapper.class, CalorieEstimator.class})
class DismissedImportPostgresTest {

  private static final String EXTERNAL_ID = "exercise-1";
  private static final String DEVICE = "fitbit-air";

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

  @Autowired private ActivityService activityService;
  @Autowired private ActivityRepository activityRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private DismissedImportRepository dismissedImportRepository;
  @Autowired private TestEntityManager entityManager;

  @MockBean private ActivityEventPublisher activityEventPublisher;

  private UUID userId;

  @BeforeEach
  void setUp() {
    userId = saveUser("dismiss@example.com");
  }

  private UUID saveUser(String email) {
    return userRepository
        .save(User.builder().email(email).passwordHash("hash").fullName("Dismiss User").build())
        .getId();
  }

  private boolean importWorkout(UUID owner, ActivitySource source) {
    ImportedWorkout workout =
        ImportedWorkout.builder()
            .externalId(EXTERNAL_ID)
            .rawType("RUN")
            .startedAt(LocalDateTime.of(2026, 3, 10, 7, 0))
            .build();
    boolean imported = activityService.importWorkout(owner, workout, DEVICE, source);
    entityManager.flush();
    entityManager.clear();
    return imported;
  }

  private Activity onlyActivity() {
    return activityRepository.findAll().stream()
        .filter(activity -> activity.getUser().getId().equals(userId))
        .findFirst()
        .orElseThrow();
  }

  private void deleteOnlyActivity() {
    activityService.deleteActivity(userId, onlyActivity().getId());
    entityManager.flush();
    entityManager.clear();
  }

  @Test
  void aDeletedSyncedWorkoutStaysDeleted() {
    importWorkout(userId, ActivitySource.IOT);
    deleteOnlyActivity();

    assertThat(importWorkout(userId, ActivitySource.IOT)).isFalse();
    assertThat(activityRepository.existsByUserIdAndExternalId(userId, EXTERNAL_ID)).isFalse();
  }

  @Test
  void anotherUserCanStillImportTheSameExternalId() {
    importWorkout(userId, ActivitySource.IOT);
    deleteOnlyActivity();

    assertThat(importWorkout(saveUser("dismiss.other@example.com"), ActivitySource.IOT)).isTrue();
  }

  @Test
  void uploadingACsvFileAgainRestoresADeletedRow() {
    importWorkout(userId, ActivitySource.CSV_IMPORT);
    deleteOnlyActivity();

    assertThat(importWorkout(userId, ActivitySource.CSV_IMPORT)).isTrue();
  }

  @Test
  void aCsvUploadIgnoresDismissedSyncedWorkouts() {
    importWorkout(userId, ActivitySource.IOT);
    deleteOnlyActivity();

    assertThat(importWorkout(userId, ActivitySource.CSV_IMPORT)).isTrue();
  }

  @Test
  void deletingAManualActivityRecordsNothing() {
    activityService.createActivity(userId, request(ActivitySource.MANUAL), ZoneOffset.UTC);
    deleteOnlyActivity();

    assertThat(dismissedImportRepository.count()).isZero();
  }

  @Test
  void deletingAgainAnIdAlreadyRecordedDoesNotFail() {
    importWorkout(userId, ActivitySource.IOT);
    deleteOnlyActivity();
    // A file upload restores the row, and an edit marks it as synced again.
    importWorkout(userId, ActivitySource.CSV_IMPORT);
    activityService.updateActivity(
        userId, onlyActivity().getId(), request(ActivitySource.IOT), ZoneOffset.UTC);

    deleteOnlyActivity();

    assertThat(dismissedImportRepository.count()).isEqualTo(1);
    assertThat(importWorkout(userId, ActivitySource.IOT)).isFalse();
  }

  private ActivityRequest request(ActivitySource source) {
    ActivityRequest request = new ActivityRequest();
    request.setActivityType(ActivityType.RUNNING);
    request.setSource(source);
    request.setStartedAt(LocalDateTime.of(2026, 3, 10, 7, 0));
    return request;
  }
}
