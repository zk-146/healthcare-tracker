package com.healthcare.activitytracker.service;

import com.healthcare.activitytracker.config.GoogleHealthProperties;
import com.healthcare.activitytracker.exception.GoogleHealthApiException;
import com.healthcare.activitytracker.model.entity.GoogleHealthConnection;
import com.healthcare.activitytracker.model.entity.SleepSession;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.model.integration.ImportedSleep;
import com.healthcare.activitytracker.repository.SleepSessionRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/** Copies a user's sleeps from Google Health into one row per sleep. */
@Service
public class GoogleHealthSleepSyncer {

  private static final Logger log = LoggerFactory.getLogger(GoogleHealthSleepSyncer.class);

  private final GoogleHealthClient client;
  private final SleepSessionRepository repository;
  private final GoogleHealthProperties properties;
  private final Clock clock;

  public GoogleHealthSleepSyncer(
      GoogleHealthClient client,
      SleepSessionRepository repository,
      GoogleHealthProperties properties,
      Clock clock) {
    this.client = client;
    this.repository = repository;
    this.properties = properties;
    this.clock = clock;
  }

  /**
   * Reads the sleeps that ended from {@code resyncDays} before the newest stored wake date, or in
   * the last {@code initialBackfillDays} if none is stored, and stores them. A sleep read again
   * overwrites its row, because Google revises a sleep once it has finished processing it.
   *
   * <p>If Google refuses or the request fails, the stored sleeps are left as they are.
   */
  public void sync(GoogleHealthConnection connection, String accessToken) {
    User user = connection.getUser();
    List<ImportedSleep> sleeps;
    try {
      sleeps = client.fetchSleepSince(accessToken, startDate(user).atStartOfDay());
    } catch (GoogleHealthApiException e) {
      // The message names the data type and the status, never any health data.
      log.warn("Skipping sleep: {}", e.getMessage());
      return;
    }

    Map<String, ImportedSleep> byId =
        sleeps.stream()
            .collect(
                Collectors.toMap(
                    ImportedSleep::getExternalId,
                    Function.identity(),
                    (first, second) -> first,
                    LinkedHashMap::new));
    Map<String, SleepSession> stored =
        repository.findByUserIdAndExternalIdIn(user.getId(), byId.keySet()).stream()
            .collect(Collectors.toMap(SleepSession::getExternalId, Function.identity()));

    repository.saveAll(
        byId.values().stream()
            .map(
                sleep -> {
                  SleepSession row = stored.get(sleep.getExternalId());
                  if (row == null) {
                    row =
                        SleepSession.builder().user(user).externalId(sleep.getExternalId()).build();
                  }
                  copy(sleep, row);
                  return row;
                })
            .toList());
  }

  private LocalDate startDate(User user) {
    LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
    LocalDate newest = repository.findNewestWakeDate(user.getId());
    if (newest == null) {
      return today.minusDays(properties.getInitialBackfillDays());
    }
    // A wake date of tomorrow, from a user ahead of UTC, must not shorten the re-read.
    LocalDate latest = newest.isAfter(today) ? today : newest;
    return latest.minusDays(properties.getResyncDays());
  }

  private static void copy(ImportedSleep sleep, SleepSession row) {
    row.setStartedAt(sleep.getStartedAt());
    row.setEndedAt(sleep.getEndedAt());
    row.setWakeDate(sleep.getWakeDate());
    row.setMinutesAsleep(sleep.getMinutesAsleep());
    row.setMinutesAwake(sleep.getMinutesAwake());
    row.setMinutesLight(sleep.getMinutesLight());
    row.setMinutesDeep(sleep.getMinutesDeep());
    row.setMinutesRem(sleep.getMinutesRem());
    row.setMainSleep(sleep.isMainSleep());
  }
}
