package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.GoogleHealthApiException;
import com.healthcare.activitytracker.model.entity.GoogleHealthConnection;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.model.integration.DailyMetric;
import com.healthcare.activitytracker.model.integration.ImportedWorkout;
import com.healthcare.activitytracker.repository.DailyHealthMetricsRepository;
import com.healthcare.activitytracker.repository.GoogleHealthConnectionRepository;
import com.healthcare.activitytracker.repository.SleepSessionRepository;
import com.healthcare.activitytracker.repository.projection.NewestMetricDates;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GoogleHealthConnectionSyncerTest {

  @Mock private GoogleHealthConnectionRepository connectionRepository;
  @Mock private GoogleHealthConnectionService connectionService;
  @Mock private GoogleHealthClient client;
  @Mock private ActivityService activityService;
  @Mock private GoogleHealthDailySyncer dailySyncer;
  @Mock private GoogleHealthSleepSyncer sleepSyncer;

  private final GoogleHealthProperties properties = new GoogleHealthProperties();
  private GoogleHealthConnectionSyncer syncer;

  private final UUID userId = UUID.randomUUID();
  private GoogleHealthConnection connection;

  @BeforeEach
  void setUp() {
    properties.setInitialBackfillDays(30);
    syncer =
        new GoogleHealthConnectionSyncer(
            connectionRepository,
            connectionService,
            client,
            activityService,
            dailySyncer,
            sleepSyncer,
            properties);

    User user = User.builder().id(userId).email("o@example.com").build();
    connection = GoogleHealthConnection.builder().id(UUID.randomUUID()).user(user).build();
  }

  @Test
  void importsNewWorkoutsAndAdvancesWatermark() {
    when(connectionService.getFreshAccessToken(connection)).thenReturn("access-token");
    LocalDateTime start = LocalDateTime.now().minusHours(2);
    ImportedWorkout workout =
        ImportedWorkout.builder().externalId("rec-1").rawType("RUN").startedAt(start).build();
    when(client.fetchWorkoutsSince(eq("access-token"), any())).thenReturn(List.of(workout));
    when(activityService.importWorkout(eq(userId), eq(workout), anyString())).thenReturn(true);

    int imported = syncer.syncConnection(connection);

    assertThat(imported).isEqualTo(1);
    verify(activityService).importWorkout(userId, workout, "fitbit-air");

    ArgumentCaptor<GoogleHealthConnection> captor =
        ArgumentCaptor.forClass(GoogleHealthConnection.class);
    verify(connectionRepository).save(captor.capture());
    assertThat(captor.getValue().getLastSyncedAt()).isEqualTo(start);
  }

  @Test
  void syncsDailyMetricsAndThenSleepAfterWorkouts() {
    when(connectionService.getFreshAccessToken(connection)).thenReturn("access-token");
    ImportedWorkout workout =
        ImportedWorkout.builder().externalId("rec-1").startedAt(LocalDateTime.now()).build();
    when(client.fetchWorkoutsSince(anyString(), any())).thenReturn(List.of(workout));

    syncer.syncConnection(connection);

    InOrder order = inOrder(activityService, dailySyncer, sleepSyncer);
    order.verify(activityService).importWorkout(userId, workout, "fitbit-air");
    order.verify(dailySyncer).sync(connection, "access-token");
    order.verify(sleepSyncer).sync(connection, "access-token");
  }

  @Test
  void everyDailyMetricFailingStillImportsWorkoutsAndSavesTheWatermark(
      @Mock DailyHealthMetricsRepository dailyRepository, @Mock NewestMetricDates newest) {
    GoogleHealthDailySyncer realDailySyncer =
        new GoogleHealthDailySyncer(client, dailyRepository, properties, Clock.systemUTC());
    GoogleHealthConnectionSyncer syncerWithDaily =
        new GoogleHealthConnectionSyncer(
            connectionRepository,
            connectionService,
            client,
            activityService,
            realDailySyncer,
            sleepSyncer,
            properties);
    when(connectionService.getFreshAccessToken(connection)).thenReturn("access-token");
    LocalDateTime start = LocalDateTime.now().minusHours(2);
    ImportedWorkout workout =
        ImportedWorkout.builder().externalId("rec-1").startedAt(start).build();
    when(client.fetchWorkoutsSince(anyString(), any())).thenReturn(List.of(workout));
    when(activityService.importWorkout(eq(userId), eq(workout), anyString())).thenReturn(true);
    when(dailyRepository.findNewestMetricDates(userId)).thenReturn(newest);
    when(client.fetchDaily(anyString(), any(), any(), any()))
        .thenThrow(new GoogleHealthApiException("refused"));

    int imported = syncerWithDaily.syncConnection(connection);

    assertThat(imported).isEqualTo(1);
    verify(client, times(DailyMetric.values().length)).fetchDaily(anyString(), any(), any(), any());
    verify(connectionRepository).save(connection);
    assertThat(connection.getLastSyncedAt()).isEqualTo(start);
  }

  @Test
  void failingSleepStillSavesWorkoutsAndDailyMetrics(@Mock SleepSessionRepository sleepRepository) {
    GoogleHealthSleepSyncer realSleepSyncer =
        new GoogleHealthSleepSyncer(client, sleepRepository, properties, Clock.systemUTC());
    GoogleHealthConnectionSyncer syncerWithSleep =
        new GoogleHealthConnectionSyncer(
            connectionRepository,
            connectionService,
            client,
            activityService,
            dailySyncer,
            realSleepSyncer,
            properties);
    when(connectionService.getFreshAccessToken(connection)).thenReturn("access-token");
    ImportedWorkout workout =
        ImportedWorkout.builder().externalId("rec-1").startedAt(LocalDateTime.now()).build();
    when(client.fetchWorkoutsSince(anyString(), any())).thenReturn(List.of(workout));
    when(activityService.importWorkout(eq(userId), eq(workout), anyString())).thenReturn(true);
    when(client.fetchSleepSince(anyString(), any()))
        .thenThrow(new GoogleHealthApiException("refused"));

    int imported = syncerWithSleep.syncConnection(connection);

    assertThat(imported).isEqualTo(1);
    verify(dailySyncer).sync(connection, "access-token");
    verify(connectionRepository).save(connection);
    verify(sleepRepository, never()).saveAll(any());
  }

  @Test
  void duplicateWorkoutsAreNotCounted() {
    when(connectionService.getFreshAccessToken(connection)).thenReturn("access-token");
    ImportedWorkout workout =
        ImportedWorkout.builder()
            .externalId("rec-dup")
            .rawType("WALK")
            .startedAt(LocalDateTime.now().minusHours(1))
            .build();
    when(client.fetchWorkoutsSince(anyString(), any())).thenReturn(List.of(workout));
    when(activityService.importWorkout(eq(userId), eq(workout), anyString())).thenReturn(false);

    int imported = syncer.syncConnection(connection);

    assertThat(imported).isZero();
  }

  @Test
  void usesBackfillWindowWhenNeverSynced() {
    when(connectionService.getFreshAccessToken(connection)).thenReturn("access-token");
    when(client.fetchWorkoutsSince(anyString(), any())).thenReturn(List.of());

    syncer.syncConnection(connection);

    ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
    verify(client).fetchWorkoutsSince(eq("access-token"), since.capture());
    // ~30 days back, allow a small execution window
    assertThat(since.getValue()).isBefore(LocalDateTime.now().minusDays(29));
    assertThat(since.getValue()).isAfter(LocalDateTime.now().minusDays(31));
  }

  @Test
  void rereadsLastSevenDays() {
    LocalDateTime watermark = LocalDateTime.of(2026, 3, 20, 8, 30);
    connection.setLastSyncedAt(watermark);
    when(connectionService.getFreshAccessToken(connection)).thenReturn("access-token");
    when(client.fetchWorkoutsSince(anyString(), any())).thenReturn(List.of());

    syncer.syncConnection(connection);

    verify(client).fetchWorkoutsSince("access-token", watermark.minusDays(7));
  }

  @Test
  void emptyResultKeepsWatermark() {
    LocalDateTime watermark = LocalDateTime.of(2026, 3, 20, 8, 30);
    connection.setLastSyncedAt(watermark);
    when(connectionService.getFreshAccessToken(connection)).thenReturn("access-token");
    when(client.fetchWorkoutsSince(anyString(), any())).thenReturn(List.of());

    syncer.syncConnection(connection);

    assertThat(connection.getLastSyncedAt()).isEqualTo(watermark);
  }

  @Test
  void clientFailureLeavesWatermark() {
    LocalDateTime watermark = LocalDateTime.of(2026, 3, 20, 8, 30);
    connection.setLastSyncedAt(watermark);
    when(connectionService.getFreshAccessToken(connection)).thenReturn("access-token");
    GoogleHealthApiException failure = new GoogleHealthApiException("read failed");
    when(client.fetchWorkoutsSince(anyString(), any())).thenThrow(failure);

    assertThatThrownBy(() -> syncer.syncConnection(connection)).isSameAs(failure);

    verify(connectionRepository, never()).save(any());
    assertThat(connection.getLastSyncedAt()).isEqualTo(watermark);
  }
}
