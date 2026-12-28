package com.healthcare.activitytracker.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.GoogleHealthApiException;
import com.healthcare.activitytracker.model.entity.GoogleHealthConnection;
import com.healthcare.activitytracker.model.entity.SleepSession;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.model.integration.ImportedSleep;
import com.healthcare.activitytracker.repository.SleepSessionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class GoogleHealthSleepSyncerTest {

  private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);

  @Mock private GoogleHealthClient client;
  @Mock private SleepSessionRepository repository;

  private final GoogleHealthProperties properties = new GoogleHealthProperties();
  private final User user = User.builder().id(UUID.randomUUID()).email("o@example.com").build();
  private final GoogleHealthConnection connection =
      GoogleHealthConnection.builder().id(UUID.randomUUID()).user(user).build();

  private GoogleHealthSleepSyncer syncer;

  @BeforeEach
  void setUp() {
    // Already the 28th in Kolkata, to show that the window follows the UTC date.
    Clock clock = Clock.fixed(Instant.parse("2026-12-27T23:30:00Z"), ZoneId.of("Asia/Kolkata"));
    syncer = new GoogleHealthSleepSyncer(client, repository, properties, clock);
  }

  private static ImportedSleep.ImportedSleepBuilder imported(String externalId) {
    return ImportedSleep.builder()
        .externalId(externalId)
        .startedAt(TODAY.minusDays(1).atTime(22, 0))
        .endedAt(TODAY.atTime(6, 0))
        .wakeDate(TODAY);
  }

  @SuppressWarnings("unchecked")
  private List<SleepSession> syncAndCaptureSaved(ImportedSleep... sleeps) {
    when(client.fetchSleepSince(eq("t"), any())).thenReturn(List.of(sleeps));
    syncer.sync(connection, "t");
    ArgumentCaptor<Iterable<SleepSession>> saved = ArgumentCaptor.forClass(Iterable.class);
    verify(repository).saveAll(saved.capture());
    List<SleepSession> rows = new ArrayList<>();
    saved.getValue().forEach(rows::add);
    return rows;
  }

  private LocalDateTime requestedSince() {
    syncer.sync(connection, "t");
    ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);
    verify(client).fetchSleepSince(eq("t"), since.capture());
    return since.getValue();
  }

  @Test
  void firstSyncBackfillsThirtyDays() {
    assertThat(requestedSince()).isEqualTo(TODAY.minusDays(30).atStartOfDay());
  }

  @Test
  void laterSyncsRereadSevenDaysBeforeTheNewestWakeDate() {
    when(repository.findNewestWakeDate(user.getId())).thenReturn(TODAY.minusDays(2));

    assertThat(requestedSince()).isEqualTo(TODAY.minusDays(9).atStartOfDay());
  }

  @Test
  void futureWakeDateDoesNotShortenTheReread() {
    when(repository.findNewestWakeDate(user.getId())).thenReturn(TODAY.plusDays(1));

    assertThat(requestedSince()).isEqualTo(TODAY.minusDays(7).atStartOfDay());
  }

  @Test
  void windowFollowsConfiguredDays() {
    properties.setInitialBackfillDays(3);

    assertThat(requestedSince()).isEqualTo(TODAY.minusDays(3).atStartOfDay());
  }

  @Test
  void storesANewSleepForTheUser() {
    ImportedSleep sleep =
        imported("s1")
            .minutesAsleep(452)
            .minutesAwake(58)
            .minutesLight(250)
            .minutesDeep(90)
            .minutesRem(112)
            .mainSleep(true)
            .build();

    assertThat(syncAndCaptureSaved(sleep))
        .singleElement()
        .usingRecursiveComparison()
        .isEqualTo(
            SleepSession.builder()
                .user(user)
                .externalId("s1")
                .startedAt(TODAY.minusDays(1).atTime(22, 0))
                .endedAt(TODAY.atTime(6, 0))
                .wakeDate(TODAY)
                .minutesAsleep(452)
                .minutesAwake(58)
                .minutesLight(250)
                .minutesDeep(90)
                .minutesRem(112)
                .mainSleep(true)
                .build());
  }

  @Test
  void rereadOverwritesTheStoredRow() {
    SleepSession stored =
        SleepSession.builder()
            .id(UUID.randomUUID())
            .user(user)
            .externalId("s1")
            .startedAt(TODAY.minusDays(1).atTime(23, 0))
            .endedAt(TODAY.atTime(5, 0))
            .wakeDate(TODAY.minusDays(1))
            .minutesAsleep(300)
            .minutesLight(200)
            .mainSleep(true)
            .build();
    when(repository.findByUserIdAndExternalIdIn(user.getId(), Set.of("s1")))
        .thenReturn(List.of(stored));

    assertThat(syncAndCaptureSaved(imported("s1").minutesAsleep(420).build()))
        .containsExactly(stored);
    assertThat(stored.getStartedAt()).isEqualTo(TODAY.minusDays(1).atTime(22, 0));
    assertThat(stored.getEndedAt()).isEqualTo(TODAY.atTime(6, 0));
    assertThat(stored.getWakeDate()).isEqualTo(TODAY);
    assertThat(stored.getMinutesAsleep()).isEqualTo(420);
    assertThat(stored.getMinutesLight()).isNull();
    assertThat(stored.isMainSleep()).isFalse();
  }

  @Test
  void sleepListedTwiceBecomesOneRow() {
    assertThat(syncAndCaptureSaved(imported("s1").build(), imported("s1").build()))
        .extracting(SleepSession::getExternalId)
        .containsExactly("s1");
  }

  @Test
  void refusedSleepIsSkipped() {
    when(client.fetchSleepSince(eq("t"), any())).thenThrow(new GoogleHealthApiException("refused"));

    syncer.sync(connection, "t");

    verify(repository, never()).saveAll(any());
  }

  @Test
  void otherFailuresPropagate() {
    when(client.fetchSleepSince(eq("t"), any())).thenThrow(new IllegalStateException("boom"));

    assertThatThrownBy(() -> syncer.sync(connection, "t"))
        .isInstanceOf(IllegalStateException.class);
  }
}
