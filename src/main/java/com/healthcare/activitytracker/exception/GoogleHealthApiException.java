package com.healthcare.activitytracker.exception;

/**
 * A Google Health API read failed. It deliberately takes no cause: HTTP and JSON exceptions quote
 * the response body, which holds health data and would end up in the logs.
 */
public class GoogleHealthApiException extends RuntimeException {
  public GoogleHealthApiException(String message) {
    super(message);
  }
}
