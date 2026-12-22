package com.ase.stammdatenverwaltung.controllers;

import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.ConstraintViolationException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Fallback for all exceptions that no other handler covers. Gives every error response the same
 * structure.
 *
 * <p>The base class maps the exceptions of Spring MVC, such as an unreadable body or an unknown
 * path, to their proper status. Only what remains is an unexpected error and becomes a 500. Its
 * details are logged, but not sent to the client.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
@Slf4j
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  /**
   * Leaves denied access to Spring Security. Its filter answers with 401 for anonymous users and
   * otherwise calls the RoleAwareAccessDeniedHandler.
   */
  @ExceptionHandler(AccessDeniedException.class)
  public void rethrowAccessDenied(AccessDeniedException ex) {
    throw ex;
  }

  /** Answers with 400 when the services reject a value. */
  @ExceptionHandler({IllegalArgumentException.class, ConstraintViolationException.class})
  public ResponseEntity<Object> handleInvalidInput(RuntimeException ex, WebRequest request) {
    return respond(ex, HttpStatus.BAD_REQUEST, ex.getMessage(), request);
  }

  /** Answers with 404 when a user or group does not exist. */
  @ExceptionHandler(EntityNotFoundException.class)
  public ResponseEntity<Object> handleNotFound(EntityNotFoundException ex, WebRequest request) {
    return respond(ex, HttpStatus.NOT_FOUND, ex.getMessage(), request);
  }

  /** Answers with 500 for everything that is not covered above, without any details. */
  @ExceptionHandler(Exception.class)
  public ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
    return respond(ex, HttpStatus.INTERNAL_SERVER_ERROR, null, request);
  }

  /** Adds the message for each invalid field, so that clients can show it next to the input. */
  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException ex,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    Map<String, String> fieldErrors = new LinkedHashMap<>();
    for (FieldError error : ex.getBindingResult().getFieldErrors()) {
      fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage());
    }

    Map<String, Object> body = createBody(status, "Validation failed", request);
    body.put("errors", fieldErrors);
    return handleExceptionInternal(ex, body, headers, status, request);
  }

  /** Called by the base class for every exception it maps. */
  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    log(ex, status, request);

    if (body instanceof Map) {
      return super.handleExceptionInternal(ex, body, headers, status, request);
    }

    String message = body instanceof ProblemDetail problem ? problem.getDetail() : null;
    return super.handleExceptionInternal(
        ex, createBody(status, message, request), headers, status, request);
  }

  private ResponseEntity<Object> respond(
      Exception ex, HttpStatus status, String message, WebRequest request) {
    Map<String, Object> body = createBody(status, message, request);
    return handleExceptionInternal(ex, body, new HttpHeaders(), status, request);
  }

  private static Map<String, Object> createBody(
      HttpStatusCode status, String message, WebRequest request) {
    HttpStatus knownStatus = HttpStatus.resolve(status.value());
    String reason = knownStatus != null ? knownStatus.getReasonPhrase() : "Error";
    boolean canShowMessage = message != null && !status.is5xxServerError();

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("status", status.value());
    body.put("error", reason);
    body.put("message", canShowMessage ? message : reason);
    body.put("endpoint", describePath(request));
    body.put("method", describeMethod(request));
    body.put("timestamp", Instant.now());
    return body;
  }

  private static void log(Exception ex, HttpStatusCode status, WebRequest request) {
    if (status.is5xxServerError()) {
      log.error("{} {} failed with {}", describeMethod(request), describePath(request), status, ex);
    } else {
      log.warn(
          "{} {} rejected with {}: {}",
          describeMethod(request),
          describePath(request),
          status,
          ex.getMessage());
    }
  }

  private static String describePath(WebRequest request) {
    return ((ServletWebRequest) request).getRequest().getRequestURI();
  }

  private static String describeMethod(WebRequest request) {
    return ((ServletWebRequest) request).getRequest().getMethod();
  }
}
