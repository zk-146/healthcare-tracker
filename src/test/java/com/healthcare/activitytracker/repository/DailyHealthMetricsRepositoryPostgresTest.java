package com.healthcare.activitytracker.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.healthcare.activitytracker.model.entity.DailyHealthMetrics;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.repository.projection.NewestMetricDates;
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
class DailyHealthMetricsRepositoryPostgresTest {

  private static final LocalDate DAY = LocalDate.of(2026, 3, 10);

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

  @Autowired private DailyHealthMetricsRepository repository;
  @Autowired private UserRepository userRepository;
  @Autowired private TestEntityManager entityManager;

  private User user;
  private User otherUser;

  @BeforeEach
  void setUp() {
    user = saveUser("daily.metrics@example.com");
    otherUser = saveUser("daily.metrics.other@example.com");
  }

  private User saveUser(String email) {
    return userRepository.save(
        User.builder().email(email).passwordHash("hash").fullName("Metrics User").build());
  }

  private DailyHealthMetrics save(User owner, LocalDate date, Integer steps) {
    return repository.saveAndFlush(
        DailyHealthMetrics.builder().user(owner).date(date).steps(steps).build());
  }

  @Test
  void savesAndReadsARowWithOnlyStepsSet() {
    save(user, DAY, 8000);
    entityManager.clear();

    DailyHealthMetrics row =
        repository.findByUserIdAndDateBetweenOrderByDateAsc(user.getId(), DAY, DAY).get(0);

    assertThat(row.getDate()).isEqualTo(DAY);
    assertThat(row.getSteps()).isEqualTo(8000);
    assertThat(row)
        .extracting(
            DailyHealthMetrics::getDistanceKm,
            DailyHealthMetrics::getCaloriesKcal,
            DailyHealthMetrics::getRestingHeartRate,
            DailyHealthMetrics::getHeartRateAvg,
            DailyHealthMetrics::getHeartRateMin,
            DailyHealthMetrics::getHeartRateMax,
            DailyHealthMetrics::getHrvMs,
            DailyHealthMetrics::getOxygenSaturationPct,
            DailyHealthMetrics::getRespiratoryRate,
            DailyHealthMetrics::getSleepTemperatureC,
            DailyHealthMetrics::getVo2Max)
        .containsOnlyNulls();
  }

  @Test
  void rejectsASecondRowForTheSameUserAndDay() {
    save(user, DAY, 8000);

    assertThatThrownBy(() -> save(user, DAY, 9000))
        .isInstanceOf(DataIntegrityViolationException.class)
        .hasMessageContaining("uk_daily_health_metrics_user_date");
  }

  @Test
  void findsOnlyTheUsersRowsInTheInclusiveRangeOldestFirst() {
    save(user, DAY.plusDays(1), 2);
    save(user, DAY, 1);
    save(user, DAY.minusDays(1), 99);
    save(user, DAY.plusDays(2), 99);
    save(otherUser, DAY, 99);

    assertThat(
            repository.findByUserIdAndDateBetweenOrderByDateAsc(user.getId(), DAY, DAY.plusDays(1)))
        .extracting(DailyHealthMetrics::getSteps)
        .containsExactly(1, 2);
  }

  @Test
  void findsTheNewestDayOfEachMetricForTheUser() {
    repository.saveAndFlush(
        DailyHealthMetrics.builder()
            .user(user)
            .date(DAY)
            .steps(1)
            .distanceKm(1.0)
            .caloriesKcal(1.0)
            .heartRateAvg(70.0)
            .restingHeartRate(60)
            .hrvMs(40.0)
            .oxygenSaturationPct(96.0)
            .respiratoryRate(14.0)
            .sleepTemperatureC(33.0)
            .vo2Max(44.0)
            .build());
    // Heart rate is marked by its average, so a later minimum alone does not count.
    repository.saveAndFlush(
        DailyHealthMetrics.builder()
            .user(user)
            .date(DAY.plusDays(3))
            .steps(2)
            .heartRateMin(50.0)
            .build());
    save(otherUser, DAY.plusDays(5), 99);

    NewestMetricDates newest = repository.findNewestMetricDates(user.getId());

    assertThat(newest.getSteps()).isEqualTo(DAY.plusDays(3));
    assertThat(
            List.of(
                newest.getDistanceKm(),
                newest.getCaloriesKcal(),
                newest.getHeartRateAvg(),
                newest.getRestingHeartRate(),
                newest.getHrvMs(),
                newest.getOxygenSaturationPct(),
                newest.getRespiratoryRate(),
                newest.getSleepTemperatureC(),
                newest.getVo2Max()))
        .containsOnly(DAY);
  }

  @Test
  void newestMetricDatesAreNullWithoutRows() {
    NewestMetricDates newest = repository.findNewestMetricDates(user.getId());

    assertThat(newest.getSteps()).isNull();
    assertThat(newest.getVo2Max()).isNull();
  }

  @Test
  void deleteAllByUserIdRemovesOnlyThatUsersRowsSoTheUserCanBeDeleted() {
    save(user, DAY, 1);
    save(otherUser, DAY, 2);
    entityManager.clear();

    assertThat(repository.deleteAllByUserId(user.getId())).isEqualTo(1);
    userRepository.deleteById(user.getId());
    userRepository.flush();

    assertThat(repository.findAll()).extracting(DailyHealthMetrics::getSteps).containsExactly(2);
  }
}
