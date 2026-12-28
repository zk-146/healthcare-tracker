package com.healthcare.activitytracker.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.healthcare.activitytracker.config.SecurityConfig;
import com.healthcare.activitytracker.model.entity.DailyHealthMetrics;
import com.healthcare.activitytracker.model.entity.SleepSession;
import com.healthcare.activitytracker.repository.DailyHealthMetricsRepository;
import com.healthcare.activitytracker.repository.SleepSessionRepository;
import com.healthcare.activitytracker.service.HealthDataService;
import com.healthcare.activitytracker.service.TokenBlacklistService;
import com.healthcare.activitytracker.util.JwtUtil;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Runs the real service so that range validation and the JSON shape are covered too. */
@WebMvcTest(HealthDataController.class)
@Import({SecurityConfig.class, HealthDataService.class})
@ActiveProfiles("test")
class HealthDataControllerTest {

  private static final UUID USER_ID = UUID.randomUUID();
  private static final LocalDate FROM = LocalDate.of(2025, 1, 1);

  @Autowired MockMvc mockMvc;
  @MockBean DailyHealthMetricsRepository dailyHealthMetricsRepository;
  @MockBean SleepSessionRepository sleepSessionRepository;
  @MockBean JwtUtil jwtUtil;
  @MockBean TokenBlacklistService tokenBlacklistService;

  private static RequestPostProcessor user() {
    Authentication auth =
        new UsernamePasswordAuthenticationToken(USER_ID, null, Collections.emptyList());
    return authentication(auth);
  }

  private ResultActions getDaily(LocalDate from, LocalDate to) throws Exception {
    return mockMvc.perform(
        get("/api/v1/health/daily")
            .with(user())
            .param("from", from.toString())
            .param("to", to.toString()));
  }

  @Test
  void getDaily_returnsTheCallersRowsWithEveryFieldAndNoUserId() throws Exception {
    when(dailyHealthMetricsRepository.findByUserIdAndDateBetweenOrderByDateAsc(
            USER_ID, FROM, FROM.plusDays(1)))
        .thenReturn(
            List.of(
                DailyHealthMetrics.builder()
                    .id(UUID.randomUUID())
                    .date(FROM)
                    .steps(8000)
                    .distanceKm(5.5)
                    .caloriesKcal(2100.0)
                    .restingHeartRate(58)
                    .heartRateAvg(72.5)
                    .heartRateMin(51.0)
                    .heartRateMax(148.0)
                    .hrvMs(42.1)
                    .oxygenSaturationPct(96.4)
                    .respiratoryRate(14.2)
                    .sleepTemperatureC(33.7)
                    .vo2Max(44.0)
                    .build()));

    getDaily(FROM, FROM.plusDays(1))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    [{"date":"2025-01-01","steps":8000,"distanceKm":5.5,"caloriesKcal":2100.0,
                      "restingHeartRate":58,"heartRateAvg":72.5,"heartRateMin":51.0,
                      "heartRateMax":148.0,"hrvMs":42.1,"oxygenSaturationPct":96.4,
                      "respiratoryRate":14.2,"sleepTemperatureC":33.7,"vo2Max":44.0}]
                    """,
                    true));
  }

  @Test
  void getDaily_writesMissingNumbersAsExplicitNulls() throws Exception {
    when(dailyHealthMetricsRepository.findByUserIdAndDateBetweenOrderByDateAsc(USER_ID, FROM, FROM))
        .thenReturn(List.of(DailyHealthMetrics.builder().date(FROM).build()));

    getDaily(FROM, FROM)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    [{"date":"2025-01-01","steps":null,"distanceKm":null,"caloriesKcal":null,
                      "restingHeartRate":null,"heartRateAvg":null,"heartRateMin":null,
                      "heartRateMax":null,"hrvMs":null,"oxygenSaturationPct":null,
                      "respiratoryRate":null,"sleepTemperatureC":null,"vo2Max":null}]
                    """,
                    true));
  }

  @Test
  void getDaily_returnsEmptyArray_whenThereAreNoRows() throws Exception {
    getDaily(FROM, FROM.plusDays(30))
        .andExpect(status().isOk())
        .andExpect(content().json("[]", true));

    verify(dailyHealthMetricsRepository)
        .findByUserIdAndDateBetweenOrderByDateAsc(USER_ID, FROM, FROM.plusDays(30));
  }

  @Test
  void getDaily_acceptsASpanOfExactly365Days() throws Exception {
    getDaily(FROM, FROM.plusDays(365)).andExpect(status().isOk());
  }

  @Test
  void getDaily_returns400_whenFromIsAfterTo() throws Exception {
    getDaily(FROM.plusDays(1), FROM)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("'from' date must not be after 'to' date"));

    verifyNoInteractions(dailyHealthMetricsRepository);
  }

  @Test
  void getDaily_returns400_whenSpanExceeds365Days() throws Exception {
    getDaily(FROM, FROM.plusDays(366))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("Date range cannot exceed 365 days (requested 366)"));

    verifyNoInteractions(dailyHealthMetricsRepository);
  }

  @Test
  void getDaily_returns401_whenUnauthenticated() throws Exception {
    mockMvc
        .perform(get("/api/v1/health/daily").param("from", "2025-01-01").param("to", "2025-01-31"))
        .andExpect(status().isUnauthorized());
  }

  private ResultActions getSleep(LocalDate from, LocalDate to) throws Exception {
    return mockMvc.perform(
        get("/api/v1/health/sleep")
            .with(user())
            .param("from", from.toString())
            .param("to", to.toString()));
  }

  private void storedSleep(SleepSession session) {
    when(sleepSessionRepository.findByUserIdAndWakeDateBetweenOrderByWakeDateAscStartedAtAsc(
            USER_ID, FROM, FROM))
        .thenReturn(List.of(session));
  }

  private static SleepSession.SleepSessionBuilder sleep() {
    return SleepSession.builder()
        .id(UUID.randomUUID())
        .externalId("users/1/dataTypes/sleep/dataPoints/s1")
        .startedAt(LocalDateTime.of(2024, 12, 31, 22, 15))
        .endedAt(LocalDateTime.of(2025, 1, 1, 6, 45))
        .wakeDate(FROM);
  }

  @Test
  void getSleep_returnsTheCallersRowsWithEveryFieldAndNoIds() throws Exception {
    storedSleep(
        sleep()
            .minutesAsleep(452)
            .minutesAwake(58)
            .minutesLight(250)
            .minutesDeep(90)
            .minutesRem(112)
            .mainSleep(true)
            .build());

    getSleep(FROM, FROM)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    [{"startedAt":"2024-12-31T22:15:00","endedAt":"2025-01-01T06:45:00",
                      "wakeDate":"2025-01-01","minutesAsleep":452,"minutesAwake":58,
                      "minutesLight":250,"minutesDeep":90,"minutesRem":112,"mainSleep":true}]
                    """,
                    true));
  }

  @Test
  void getSleep_writesMissingMinutesAsExplicitNulls() throws Exception {
    storedSleep(sleep().build());

    getSleep(FROM, FROM)
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json(
                    """
                    [{"startedAt":"2024-12-31T22:15:00","endedAt":"2025-01-01T06:45:00",
                      "wakeDate":"2025-01-01","minutesAsleep":null,"minutesAwake":null,
                      "minutesLight":null,"minutesDeep":null,"minutesRem":null,"mainSleep":false}]
                    """,
                    true));
  }

  @Test
  void getSleep_returns400_whenFromIsAfterTo() throws Exception {
    getSleep(FROM.plusDays(1), FROM)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("'from' date must not be after 'to' date"));

    verifyNoInteractions(sleepSessionRepository);
  }

  @Test
  void getSleep_returns400_whenSpanExceeds365Days() throws Exception {
    getSleep(FROM, FROM.plusDays(366))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("Date range cannot exceed 365 days (requested 366)"));

    verifyNoInteractions(sleepSessionRepository);
  }

  @Test
  void getSleep_returns401_whenUnauthenticated() throws Exception {
    mockMvc
        .perform(get("/api/v1/health/sleep").param("from", "2025-01-01").param("to", "2025-01-31"))
        .andExpect(status().isUnauthorized());
  }
}
