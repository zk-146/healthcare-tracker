package com.healthcare.activitytracker.exception;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @ExceptionHandler(ResourceNotFoundException.class)
  public ResponseEntity<Map<String, Object>> handleNotFound(ResourceNotFoundException ex) {
    log.warn("Resource not found: {}", ex.getMessage());
    return buildResponse(HttpStatus.NOT_FOUND, ex.getMessage());
  }

  @ExceptionHandler(UnauthorizedException.class)
  public ResponseEntity<Map<String, Object>> handleUnauthorized(UnauthorizedException ex) {
    log.warn("Unauthorized: {}", ex.getMessage());
    return buildResponse(HttpStatus.UNAUTHORIZED, ex.getMessage());
  }

  @ExceptionHandler(ResourceConflictException.class)
  public ResponseEntity<Map<String, Object>> handleConflict(ResourceConflictException ex) {
    log.warn("Conflict: {}", ex.getMessage());
    return buildResponse(HttpStatus.CONFLICT, ex.getMessage());
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
    Map<String, String> fieldErrors = new HashMap<>();
    for (FieldError error : ex.getBindingResult().getFieldErrors()) {
      fieldErrors.put(error.getField(), error.getDefaultMessage());
    }
    // Capture class-level constraint violations
    ex.getBindingResult()
        .getGlobalErrors()
        .forEach(error -> fieldErrors.put(error.getObjectName(), error.getDefaultMessage()));

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("error", "Validation failed");
    body.put("details", fieldErrors);
    body.put("timestamp", Instant.now().toString());

    return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
  }

  /**
   * Same response shape as {@link #handleValidation}, for a single-field rule enforced outside Bean
   * Validation (e.g. one that needs the caller's timezone, which a {@code ConstraintValidator}
   * cannot see).
   */
  @ExceptionHandler(FieldValidationException.class)
  public ResponseEntity<Map<String, Object>> handleFieldValidation(FieldValidationException ex) {
    log.warn("Validation failed for field '{}': {}", ex.getField(), ex.getMessage());
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("error", "Validation failed");
    body.put("details", Map.of(ex.getField(), ex.getMessage()));
    body.put("timestamp", Instant.now().toString());

    return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(body);
  }

  @ExceptionHandler(CsvImportException.class)
  public ResponseEntity<Map<String, Object>> handleCsvImport(CsvImportException ex) {
    log.warn("CSV import rejected: {}", ex.getMessage());
    return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  public ResponseEntity<Map<String, Object>> handleMaxUploadSize(
      MaxUploadSizeExceededException ex) {
    log.warn("Uploaded file exceeds the configured size limit");
    return buildResponse(
        HttpStatus.PAYLOAD_TOO_LARGE, "Uploaded file exceeds the maximum allowed size");
  }

  @ExceptionHandler(MissingServletRequestParameterException.class)
  public ResponseEntity<Map<String, Object>> handleMissingParam(
      MissingServletRequestParameterException ex) {
    log.warn("Missing required parameter: {}", ex.getMessage());
    return buildResponse(
        HttpStatus.BAD_REQUEST, "Required parameter '" + ex.getParameterName() + "' is missing");
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException ex) {
    log.warn("Illegal argument: {}", ex.getMessage());
    return buildResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<Map<String, Object>> handleDataIntegrity(
      DataIntegrityViolationException ex) {
    log.error("Data integrity violation", ex);
    return buildResponse(HttpStatus.CONFLICT, "Data integrity violation");
  }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  public ResponseEntity<Map<String, Object>> handleOptimisticLocking(
      OptimisticLockingFailureException ex) {
    log.warn("Concurrent modification detected: {}", ex.getMessage());
    return buildResponse(
        HttpStatus.CONFLICT,
        "This record was modified by another request. Please refresh and try again.");
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<Map<String, Object>> handleMessageNotReadable(
      HttpMessageNotReadableException ex) {
    log.warn("Malformed request body: {}", ex.getMessage());
    return buildResponse(HttpStatus.BAD_REQUEST, "Malformed request body");
  }

  /**
   * An unconvertible {@code @RequestParam}/{@code @PathVariable} (bad date, unknown enum constant,
   * malformed UUID) is a client error. Without this handler these fall through to {@link
   * #handleGeneral} and surface as 500s.
   */
  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  public ResponseEntity<Map<String, Object>> handleTypeMismatch(
      MethodArgumentTypeMismatchException ex) {
    log.warn("Type mismatch for parameter '{}': {}", ex.getName(), ex.getMessage());
    Class<?> required = ex.getRequiredType();
    String message =
        "Parameter '"
            + ex.getName()
            + "' has an invalid value"
            + (required == null ? "" : "; expected type " + required.getSimpleName());
    return buildResponse(HttpStatus.BAD_REQUEST, message);
  }

  /**
   * A missing static resource (e.g. a bad asset path, or a client hitting a stale hashed filename)
   * is a 404, not a server error. Without this handler it falls through to {@link #handleGeneral}
   * and surfaces as a 500 — this is what SecurityConfigTest's
   * staticShellIsNotRejectedAsUnauthorized guards against.
   */
  @ExceptionHandler(NoResourceFoundException.class)
  public ResponseEntity<Map<String, Object>> handleNoResourceFound(NoResourceFoundException ex) {
    return buildResponse(HttpStatus.NOT_FOUND, "Not found");
  }

  /**
   * A controller-thrown {@code ResponseStatusException} (e.g. 503 when an optional integration is
   * disabled) carries its own status and reason. Without this handler it falls through to {@link
   * #handleGeneral} — the {@code Exception.class} handler below takes precedence over Spring's
   * default {@code ResponseStatusExceptionResolver} — and always surfaces as a 500 regardless of
   * the status the controller set.
   */
  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Map<String, Object>> handleResponseStatus(ResponseStatusException ex) {
    log.warn("Response status exception: {}", ex.getMessage());
    HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
    return buildResponse(
        status == null ? HttpStatus.INTERNAL_SERVER_ERROR : status, ex.getReason());
  }

  /**
   * Google refused or failed a read made on the caller's behalf, so the fault is upstream: 502. The
   * exception message describes our request to Google and is logged, not returned.
   */
  @ExceptionHandler(GoogleHealthApiException.class)
  public ResponseEntity<Map<String, Object>> handleGoogleHealthApi(GoogleHealthApiException ex) {
    log.warn("Google Health read failed: {}", ex.getMessage());
    return buildResponse(
        HttpStatus.BAD_GATEWAY,
        "Google Health could not be read. Check that the Google Health API is enabled for your"
            + " Cloud project, then try again.");
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, Object>> handleGeneral(Exception ex) {
    log.error("Unhandled exception", ex);
    return buildResponse(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
  }

  private ResponseEntity<Map<String, Object>> buildResponse(HttpStatus status, String message) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("error", message);
    body.put("details", null);
    body.put("timestamp", Instant.now().toString());
    return ResponseEntity.status(status).body(body);
  }
}
