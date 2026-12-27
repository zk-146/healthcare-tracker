package com.healthcare.activitytracker.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.healthcare.activitytracker.model.entity.SleepSession;
import com.healthcare.activitytracker.model.entity.User;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Runs against real PostgreSQL so the Flyway migration is exercised and checked against the entity
 * (see {@link ActivityRepositoryPostgresTest}).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
class SleepSessionRepositoryPostgresTest {

  private static final LocalDate DAY = LocalDate.of(2026, 3, 10);

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

  @Autowired private SleepSessionRepository repository;
  @Autowired private UserRepository userRepository;
  @Autowired private TestEntityManager entityManager;

  private User user;
  private User otherUser;

  @BeforeEach
  void setUp() {
    user = saveUser("sleep@example.com");
    otherUser = saveUser("sleep.other@example.com");
  }

  private User saveUser(String email) {
    return userRepository.save(
        User.builder().email(email).passwordHash("hash").fullName("Sleep User").build());
  }

  private SleepSession save(User owner, String externalId, LocalDate wakeDate, int startHour) {
    return repository.saveAndFlush(
        SleepSession.builder()
            .user(owner)
            .externalId(externalId)
            .startedAt(wakeDate.atTime(startHour, 0))
            .endedAt(wakeDate.atTime(startHour + 1, 0))
            .wakeDate(wakeDate)
            .build());
  }

  @Test
  void savesAndReadsARowWithoutMinutes() {
    save(user, "s1", DAY, 1);
    entityManager.clear();

    SleepSession row = repository.findByUserIdAndExternalIdIn(user.getId(), List.of("s1")).get(0);

    assertThat(row.getStartedAt()).isEqualTo(DAY.atTime(1, 0));
    assertThat(row.getEndedAt()).isEqualTo(DAY.atTime(2, 0));
    assertThat(row.getWakeDate()).isEqualTo(DAY);
    assertThat(row.isMainSleep()).isFalse();
    assertThat(row)
        .extracting(
            SleepSession::getMinutesAsleep,
            SleepSession::getMinutesAwake,
            SleepSession::getMinutesLight,
            SleepSession::getMinutesDeep,
            SleepSession::getMinutesRem)
        .containsOnlyNulls();
  }

  @Test
  void rejectsASecondRowForTheSameUserAndExternalId() {
    save(user, "s1", DAY, 1);
    save(otherUser, "s1", DAY, 1);

    assertThatThrownBy(() -> save(user, "s1", DAY.plusDays(1), 1))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("uk_sleep_sessions_user_external_id");
  }

  @Test
  void findsTheUsersRowsInTheInclusiveWakeDateRangeByDateThenStart() {
    save(user, "next", DAY.plusDays(1), 1);
    save(user, "nap", DAY, 14);
    save(user, "night", DAY, 1);
    save(user, "before", DAY.minusDays(1), 1);
    save(user, "after", DAY.plusDays(2), 1);
    save(otherUser, "other", DAY, 1);

    assertThat(
            repository.findByUserIdAndWakeDateBetweenOrderByWakeDateAscStartedAtAsc(
                user.getId(), DAY, DAY.plusDays(1)))
        .extracting(SleepSession::getExternalId)
        .containsExactly("night", "nap", "next");
  }

  @Test
  void findsTheUsersNewestWakeDate() {
    assertThat(repository.findNewestWakeDate(user.getId())).isNull();

    save(user, "s1", DAY, 1);
    save(user, "s2", DAY.minusDays(3), 1);
    save(otherUser, "s3", DAY.plusDays(5), 1);

    assertThat(repository.findNewestWakeDate(user.getId())).isEqualTo(DAY);
  }

  @Test
  void deleteAllByUserIdRemovesOnlyThatUsersRowsSoTheUserCanBeDeleted() {
    save(user, "mine", DAY, 1);
    save(otherUser, "theirs", DAY, 1);
    entityManager.clear();

    assertThat(repository.deleteAllByUserId(user.getId())).isEqualTo(1);
    userRepository.deleteById(user.getId());
    userRepository.flush();

    assertThat(repository.findAll())
        .extracting(SleepSession::getExternalId)
        .containsExactly("theirs");
  }
}
