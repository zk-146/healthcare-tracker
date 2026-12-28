package com.healthcare.activitytracker.service;

import com.healthcare.activitytracker.exception.FieldValidationException;
import com.healthcare.activitytracker.exception.ResourceNotFoundException;
import com.healthcare.activitytracker.model.dto.ActivityRequest;
import com.healthcare.activitytracker.model.dto.ActivityResponse;
import com.healthcare.activitytracker.model.entity.Activity;
import com.healthcare.activitytracker.model.entity.DismissedImport;
import com.healthcare.activitytracker.model.entity.User;
import com.healthcare.activitytracker.model.enums.ActivitySource;
import com.healthcare.activitytracker.model.enums.ActivityType;
import com.healthcare.activitytracker.model.event.ActivityCreatedEvent;
import com.healthcare.activitytracker.model.integration.ImportedWorkout;
import com.healthcare.activitytracker.repository.ActivityRepository;
import com.healthcare.activitytracker.repository.DismissedImportRepository;
import com.healthcare.activitytracker.repository.UserRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ActivityService {

  private static final Logger log = LoggerFactory.getLogger(ActivityService.class);

  /** Hard cap on page size enforced at the service layer (defence-in-depth). */
  @Value("${spring.data.web.pageable.max-page-size:100}")
  private int maxPageSize;

  private final ActivityRepository activityRepository;
  private final UserRepository userRepository;
  private final ActivityEventPublisher activityEventPublisher;
  private final ActivityTypeMapper activityTypeMapper;
  private final CalorieEstimator calorieEstimator;
  private final DismissedImportRepository dismissedImportRepository;

  public ActivityService(
      ActivityRepository activityRepository,
      UserRepository userRepository,
      ActivityEventPublisher activityEventPublisher,
      ActivityTypeMapper activityTypeMapper,
      CalorieEstimator calorieEstimator,
      DismissedImportRepository dismissedImportRepository) {
    this.activityRepository = activityRepository;
    this.userRepository = userRepository;
    this.activityEventPublisher = activityEventPublisher;
    this.activityTypeMapper = activityTypeMapper;
    this.calorieEstimator = calorieEstimator;
    this.dismissedImportRepository = dismissedImportRepository;
  }

  /**
   * Rejects a startedAt/endedAt that is in the future <em>for the caller</em>. ActivityRequest
   * carries zoneless wall-clock times in the caller's own timezone (see its field docs), so this
   * must compare against {@code LocalDateTime.now(zone)} for the caller's resolved zone — never the
   * server's own clock, which is what a bare {@code @PastOrPresent} on the DTO would do and why
   * that annotation was removed from ActivityRequest in favor of this check.
   */
  private void validateNotFuture(ActivityRequest request, ZoneId zone) {
    LocalDateTime now = LocalDateTime.now(zone);
    if (request.getStartedAt() != null && request.getStartedAt().isAfter(now)) {
      throw new FieldValidationException("startedAt", "Start time cannot be in the future");
    }
    if (request.getEndedAt() != null && request.getEndedAt().isAfter(now)) {
      throw new FieldValidationException("endedAt", "End time cannot be in the future");
    }
  }

  /** Uses the client-supplied calories when present, otherwise a server-side MET estimate. */
  private Double resolveCalories(ActivityRequest request, User user) {
    if (request.getCaloriesBurned() != null) {
      return request.getCaloriesBurned();
    }
    return calorieEstimator
        .estimateCalories(
            request.getActivityType(), request.getDurationMinutes(), request.getDistanceKm(), user)
        .orElse(null);
  }

  /**
   * Persists a workout imported from an external source (e.g. Google Health / Fitbit) and publishes
   * the same {@code ACTIVITY_CREATED} event manual entries produce, so streak-milestone detection
   * runs for imported activities too.
   *
   * <p>Idempotent: if a workout with the same {@code externalId} already exists for the user,
   * nothing is written and {@code false} is returned. This lets the scheduled sync re-poll
   * overlapping windows safely. A device-synced ({@code IOT}) workout that the user has deleted is
   * skipped too.
   *
   * @param userId the owner importing the workout
   * @param workout the provider-neutral workout to import
   * @param deviceLabel value stored in {@code device_id} (e.g. "fitbit-air")
   * @return {@code true} if a new activity was created, {@code false} if it was skipped
   * @throws com.healthcare.activitytracker.exception.ResourceNotFoundException if the user does not
   *     exist
   */
  @Transactional
  public boolean importWorkout(UUID userId, ImportedWorkout workout, String deviceLabel) {
    return importWorkout(userId, workout, deviceLabel, ActivitySource.IOT);
  }

  /**
   * Same as {@link #importWorkout(UUID, ImportedWorkout, String)} but lets the caller specify the
   * {@link ActivitySource} to tag the resulting activity with (e.g. {@code CSV_IMPORT} for
   * bulk-loaded exports rather than {@code IOT} for live device syncs).
   */
  @Transactional
  public boolean importWorkout(
      UUID userId, ImportedWorkout workout, String deviceLabel, ActivitySource source) {
    if (workout.getExternalId() != null
        && activityRepository.existsByUserIdAndExternalId(userId, workout.getExternalId())) {
      log.debug("Skipping an already-imported workout for user {}", userId);
      return false;
    }
    // Only syncs honour a deletion: uploading a file again is deliberate and may restore rows.
    if (source == ActivitySource.IOT
        && workout.getExternalId() != null
        && dismissedImportRepository.existsByUserIdAndExternalId(userId, workout.getExternalId())) {
      log.debug("Skipping a workout user {} deleted", userId);
      return false;
    }

    User user =
        userRepository
            .findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException("User not found"));

    Activity activity =
        Activity.builder()
            .user(user)
            .activityType(activityTypeMapper.map(workout.getRawType()))
            .source(source)
            .deviceId(deviceLabel)
            .externalId(workout.getExternalId())
            .startedAt(workout.getStartedAt())
            .endedAt(workout.getEndedAt())
            .durationMinutes(workout.getDurationMinutes())
            .distanceKm(workout.getDistanceKm())
            .caloriesBurned(workout.getCaloriesBurned())
            .heartRateAvg(workout.getHeartRateAvg())
            .steps(workout.getSteps())
            .build();

    activity = activityRepository.saveAndFlush(activity);
    log.info("Imported activity {} [type={}]", activity.getId(), activity.getActivityType());

    activityEventPublisher.publishActivityCreated(toEvent(activity));
    return true;
  }

  /**
   * Creates a new activity record for the given user and publishes an {@code ACTIVITY_CREATED}
   * event to Kafka.
   *
   * @param userId the authenticated user's ID
   * @param request the activity details to persist
   * @param zone the caller's resolved timezone, used only to validate startedAt/endedAt are not in
   *     the future for that caller (see {@link #validateNotFuture})
   * @return the persisted activity as a response DTO
   * @throws com.healthcare.activitytracker.exception.ResourceNotFoundException if the user does not
   *     exist
   * @throws com.healthcare.activitytracker.exception.FieldValidationException if startedAt or
   *     endedAt is in the future for the caller
   */
  @Transactional
  public ActivityResponse createActivity(UUID userId, ActivityRequest request, ZoneId zone) {
    validateNotFuture(request, zone);
    User user =
        userRepository
            .findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException("User not found"));

    Activity activity =
        Activity.builder()
            .user(user)
            .activityType(request.getActivityType())
            .source(request.getSource())
            .deviceId(request.getDeviceId())
            .startedAt(request.getStartedAt())
            .endedAt(request.getEndedAt())
            .durationMinutes(request.getDurationMinutes())
            .distanceKm(request.getDistanceKm())
            .caloriesBurned(resolveCalories(request, user))
            .heartRateAvg(request.getHeartRateAvg())
            .steps(request.getSteps())
            .notes(request.getNotes())
            .build();

    activity = activityRepository.saveAndFlush(activity);
    log.info(
        "Activity created: {} [type={}, source={}]",
        activity.getId(),
        activity.getActivityType(),
        activity.getSource());

    activityEventPublisher.publishActivityCreated(toEvent(activity));

    return toResponse(activity);
  }

  private ActivityCreatedEvent toEvent(Activity activity) {
    return ActivityCreatedEvent.builder()
        .eventId(UUID.randomUUID())
        .eventType("ACTIVITY_CREATED")
        // All event/audit timestamps use UTC regardless of the server's default zone
        .occurredAt(LocalDateTime.now(ZoneOffset.UTC))
        .activityId(activity.getId())
        .userId(activity.getUser().getId())
        .activityType(activity.getActivityType())
        .source(activity.getSource())
        .durationMinutes(activity.getDurationMinutes())
        .caloriesBurned(activity.getCaloriesBurned())
        .distanceKm(activity.getDistanceKm())
        .startedAt(activity.getStartedAt())
        .build();
  }

  /**
   * Returns a paginated list of activities for the given user, with optional filters. Page size is
   * capped at {@code spring.data.web.pageable.max-page-size} regardless of the requested value.
   *
   * @param userId the authenticated user's ID
   * @param type optional filter by activity type
   * @param source optional filter by activity source
   * @param from optional inclusive start date (activities on or after this date)
   * @param to optional inclusive end date (activities on or before this date)
   * @param pageable pagination and sort parameters
   * @return a page of matching activities ordered by {@code startedAt} descending
   */
  @Transactional(readOnly = true)
  public Page<ActivityResponse> getActivities(
      UUID userId,
      ActivityType type,
      ActivitySource source,
      LocalDate from,
      LocalDate to,
      Pageable pageable) {
    // Cap page size — defence-in-depth in case Spring's max-page-size config is bypassed
    if (pageable.getPageSize() > maxPageSize) {
      pageable = PageRequest.of(pageable.getPageNumber(), maxPageSize, pageable.getSort());
    }
    log.debug(
        "Listing activities for user {} [type={}, source={}, from={}, to={}]",
        userId,
        type,
        source,
        from,
        to);
    LocalDateTime fromDt = from != null ? from.atStartOfDay() : null;
    LocalDateTime toDt = to != null ? to.atTime(LocalTime.MAX) : null;
    return activityRepository
        .findByFilters(userId, fromDt, toDt, type, source, pageable)
        .map(this::toResponse);
  }

  /**
   * Retrieves a single activity by ID, scoped to the requesting user.
   *
   * @param userId the authenticated user's ID
   * @param activityId the activity to fetch
   * @return the activity as a response DTO
   * @throws com.healthcare.activitytracker.exception.ResourceNotFoundException if the activity does
   *     not exist or belongs to a different user
   */
  @Transactional(readOnly = true)
  public ActivityResponse getActivity(UUID userId, UUID activityId) {
    log.debug("Fetching activity {} for user {}", activityId, userId);
    Activity activity =
        activityRepository
            .findByIdAndUserId(activityId, userId)
            .orElseThrow(() -> new ResourceNotFoundException("Activity not found"));
    return toResponse(activity);
  }

  /**
   * Replaces all mutable fields of an existing activity with values from the request.
   *
   * @param userId the authenticated user's ID
   * @param activityId the activity to update
   * @param request the new activity details
   * @param zone the caller's resolved timezone, used only to validate startedAt/endedAt are not in
   *     the future for that caller (see {@link #validateNotFuture})
   * @return the updated activity as a response DTO
   * @throws com.healthcare.activitytracker.exception.ResourceNotFoundException if the activity does
   *     not exist or belongs to a different user
   * @throws com.healthcare.activitytracker.exception.FieldValidationException if startedAt or
   *     endedAt is in the future for the caller
   */
  @Transactional
  public ActivityResponse updateActivity(
      UUID userId, UUID activityId, ActivityRequest request, ZoneId zone) {
    validateNotFuture(request, zone);
    Activity activity =
        activityRepository
            .findByIdAndUserId(activityId, userId)
            .orElseThrow(() -> new ResourceNotFoundException("Activity not found"));

    activity.setActivityType(request.getActivityType());
    activity.setSource(request.getSource());
    activity.setDeviceId(request.getDeviceId());
    activity.setStartedAt(request.getStartedAt());
    activity.setEndedAt(request.getEndedAt());
    activity.setDurationMinutes(request.getDurationMinutes());
    activity.setDistanceKm(request.getDistanceKm());
    activity.setCaloriesBurned(resolveCalories(request, activity.getUser()));
    activity.setHeartRateAvg(request.getHeartRateAvg());
    activity.setSteps(request.getSteps());
    activity.setNotes(request.getNotes());

    activity = activityRepository.save(activity);
    log.info("Activity updated: {}", activity.getId());

    return toResponse(activity);
  }

  /**
   * Permanently deletes an activity record, scoped to the requesting user. Deleting a device-synced
   * activity also records its source id, so that later syncs do not bring it back.
   *
   * @param userId the authenticated user's ID
   * @param activityId the activity to delete
   * @throws com.healthcare.activitytracker.exception.ResourceNotFoundException if the activity does
   *     not exist or belongs to a different user
   */
  @Transactional
  public void deleteActivity(UUID userId, UUID activityId) {
    Activity activity =
        activityRepository
            .findByIdAndUserId(activityId, userId)
            .orElseThrow(() -> new ResourceNotFoundException("Activity not found"));

    if (activity.getSource() == ActivitySource.IOT && activity.getExternalId() != null) {
      dismissImport(activity);
    }
    activityRepository.delete(activity);
    log.info("Activity deleted: {}", activityId);
  }

  private void dismissImport(Activity activity) {
    UUID userId = activity.getUser().getId();
    if (dismissedImportRepository.existsByUserIdAndExternalId(userId, activity.getExternalId())) {
      return;
    }
    dismissedImportRepository.save(
        DismissedImport.builder()
            .user(activity.getUser())
            .externalId(activity.getExternalId())
            .dismissedAt(LocalDateTime.now(ZoneOffset.UTC))
            .build());
  }

  private ActivityResponse toResponse(Activity activity) {
    return ActivityResponse.builder()
        .id(activity.getId())
        .activityType(activity.getActivityType())
        .source(activity.getSource())
        .deviceId(activity.getDeviceId())
        .startedAt(activity.getStartedAt())
        .endedAt(activity.getEndedAt())
        .durationMinutes(activity.getDurationMinutes())
        .distanceKm(activity.getDistanceKm())
        .caloriesBurned(activity.getCaloriesBurned())
        .heartRateAvg(activity.getHeartRateAvg())
        .steps(activity.getSteps())
        .notes(activity.getNotes())
        .createdAt(activity.getCreatedAt())
        .updatedAt(activity.getUpdatedAt())
        .build();
  }
}
