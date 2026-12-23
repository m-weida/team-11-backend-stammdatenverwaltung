package com.ase.stammdatenverwaltung.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/**
 * Body of every error response.
 *
 * @param errors message per invalid field, only for failed validations
 * @param timestamp milliseconds since 1970
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
    int status,
    String error,
    String message,
    Map<String, String> errors,
    String endpoint,
    String method,
    long timestamp) {

  /**
   * Creates the response for a request.
   *
   * @param message shown to the client. Ignored for server errors, because it could contain
   *     internal details, and replaced by the name of the status if null.
   */
  public static ErrorResponse of(
      HttpStatusCode status, String message, HttpServletRequest request) {
    HttpStatus knownStatus = HttpStatus.resolve(status.value());
    String error = knownStatus != null ? knownStatus.getReasonPhrase() : "Error";
    boolean canShowMessage = message != null && !status.is5xxServerError();

    return new ErrorResponse(
        status.value(),
        error,
        canShowMessage ? message : error,
        null,
        request.getRequestURI(),
        request.getMethod(),
        System.currentTimeMillis());
  }

  /** Adds the messages for invalid fields. */
  public ErrorResponse withErrors(Map<String, String> fieldErrors) {
    return new ErrorResponse(status, error, message, fieldErrors, endpoint, method, timestamp);
  }
}
