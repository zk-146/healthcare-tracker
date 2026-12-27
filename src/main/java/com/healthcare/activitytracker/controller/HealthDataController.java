package com.healthcare.activitytracker.controller;

import com.healthcare.activitytracker.model.dto.DailyHealthResponse;
import com.healthcare.activitytracker.model.dto.SleepResponse;
import com.healthcare.activitytracker.service.HealthDataService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Health data", description = "Health numbers imported from the user's device")
@RestController
@RequestMapping("/api/v1/health")
public class HealthDataController {

  private final HealthDataService healthDataService;

  public HealthDataController(HealthDataService healthDataService) {
    this.healthDataService = healthDataService;
  }

  @Operation(summary = "Get daily health numbers for a date range")
  @GetMapping("/daily")
  public ResponseEntity<List<DailyHealthResponse>> getDaily(
      Authentication auth,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
    UUID userId = (UUID) auth.getPrincipal();
    return ResponseEntity.ok(healthDataService.getDaily(userId, from, to));
  }

  @Operation(summary = "Get sleeps for a range of wake dates")
  @GetMapping("/sleep")
  public ResponseEntity<List<SleepResponse>> getSleep(
      Authentication auth,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
    UUID userId = (UUID) auth.getPrincipal();
    return ResponseEntity.ok(healthDataService.getSleep(userId, from, to));
  }
}
