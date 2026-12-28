package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.healthcare.activitytracker.config.ClockConfig;
import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.GoogleHealthApiException;
import com.healthcare.activitytracker.model.entity.DailyHealthMetrics;
import com.healthcare.activitytracker.model.entity.GoogleHealthConnection;
import com.healthcare.activitytracker.model.entity.SleepSession;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.model.enums.ConnectionStatus;
import com.healthcare.activitytracker.model.integration.DailyMetric;
import com.healthcare.activitytracker.model.integration.ImportedSleep;
import com.healthcare.activitytracker.model.integration.ImportedWorkout;
import com.healthcare.activitytracker.repository.ActivityRepository;
import com.healthcare.activitytracker.repository.DailyHealthMetricsRepository;
import com.healthcare.activitytracker.repository.GoogleHealthConnectionRepository;
import com.healthcare.activitytracker.repository.SleepSessionRepository;
import com.healthcare.activitytracker.repository.UserRepository;
import com.healthcare.activitytracker.util.TokenCipher;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * What a failed sync leaves in the database. There is no test transaction, so that each sync
 * commits or rolls back its own, as in production.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers(disabledWithoutDocker = true)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({
  ActivityService.class,
  ActivityTypeMapper.class,
  CalorieEstimator.class,
  ClockConfig.class,
  GoogleHealthConnectionService.class,
  GoogleHealthConnectionSyncer.class,
  GoogleHealthDailySyncer.class,
  GoogleHealthProperties.class,
  GoogleHealthSleepSyncer.class
})
class GoogleHealthSyncPostgresTest {

  private static final LocalDateTime WATERMARK = LocalDateTime.of(2026, 3, 9, 7, 0);

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine");

  @Autowired private GoogleHealthConnectionSyncer syncer;
  @Autowired private GoogleHealthConnectionRepository connectionRepository;
  @Autowired private UserRepository userRepository;
  @Autowired private ActivityRepository activityRepository;
  @Autowired private DailyHealthMetricsRepository dailyRepository;
  @Autowired private SleepSessionRepository sleepRepository;

  @MockBean private ActivityEventPublisher activityEventPublisher;
  @MockBean private GoogleHealthClient client;
  @MockBean private GoogleHealthOAuthService oauthService;
  @MockBean private NotificationService notificationService;
  @MockBean private TokenCipher tokenCipher;

  private final LocalDate today = LocalDate.now(ZoneOffset.UTC);
  private GoogleHealthConnection connection;

  @BeforeEach
  void setUp() throws Exception {
    activityRepository.deleteAll();
    dailyRepository.deleteAll();
    sleepRepository.deleteAll();
    User user =
        userRepository.save(
            User.builder()
                .email(UUID.randomUUID() + "@example.com")
                .passwordHash("hash")
                .fullName("Sync User")
                .build());
    connection =
        connectionRepository.save(
            GoogleHealthConnection.builder()
                .user(user)
                .accessToken("enc-access")
                .refreshToken("enc-refresh")
                .tokenExpiresAt(LocalDateTime.now().plusHours(1))
                .status(ConnectionStatus.CONNECTED)
                .lastSyncedAt(WATERMARK)
                .build());

    when(tokenCipher.decrypt("enc-access")).thenReturn("access");
    JsonNode steps = new ObjectMapper().readTree("{\"countSum\":\"6307\"}");
    when(client.fetchDaily(any(), any(), any(), any())).thenReturn(Map.of());
    when(client.fetchDaily(any(), eq(DailyMetric.STEPS), any(), any()))
        .thenReturn(Map.of(today, steps));
    when(client.fetchSleepSince(any(), any()))
        .thenReturn(
            List.of(
                ImportedSleep.builder()
                    .externalId("sleep-1")
                    .startedAt(today.atStartOfDay().minusHours(1))
                    .endedAt(today.atTime(6, 0))
                    .wakeDate(today)
                    .mainSleep(true)
                    .build()));
  }

  private LocalDateTime storedWatermark() {
    return connectionRepository.findById(connection.getId()).orElseThrow().getLastSyncedAt();
  }

  @Test
  void refusedWorkoutsStillStoreDailyNumbersAndSleep() {
    GoogleHealthApiException refused = new GoogleHealthApiException("HTTP 403");
    when(client.fetchWorkoutsSince(any(), any())).thenThrow(refused);

    assertThatThrownBy(() -> syncer.syncConnection(connection)).isSameAs(refused);

    assertThat(dailyRepository.findAll())
        .extracting(DailyHealthMetrics::getSteps)
        .containsExactly(6307);
    assertThat(sleepRepository.findAll())
        .extracting(SleepSession::getExternalId)
        .containsExactly("sleep-1");
    assertThat(activityRepository.count()).isZero();
    assertThat(storedWatermark()).isEqualTo(WATERMARK);
  }

  @Test
  void aFailureWhileImportingRollsTheWholeSyncBack() {
    when(client.fetchWorkoutsSince(any(), any()))
        .thenReturn(List.of(workout("exercise-1"), workout("exercise-2")));
    IllegalStateException failure = new IllegalStateException("import failed");
    doNothing().doThrow(failure).when(activityEventPublisher).publishActivityCreated(any());

    assertThatThrownBy(() -> syncer.syncConnection(connection)).isSameAs(failure);

    assertThat(activityRepository.count()).isZero();
    assertThat(dailyRepository.count()).isZero();
    assertThat(sleepRepository.count()).isZero();
    assertThat(storedWatermark()).isEqualTo(WATERMARK);
  }

  private ImportedWorkout workout(String externalId) {
    return ImportedWorkout.builder()
        .externalId(externalId)
        .rawType("RUNNING")
        .startedAt(today.atTime(0, 1))
        .build();
  }
}
