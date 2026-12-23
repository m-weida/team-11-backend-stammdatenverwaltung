package com.ase.stammdatenverwaltung.controllers;

import com.ase.stammdatenverwaltung.dto.ErrorResponse;
import com.ase.stammdatenverwaltung.exceptions.DuplicateValueException;
import com.ase.stammdatenverwaltung.exceptions.InvalidInputException;
import com.ase.stammdatenverwaltung.exceptions.ProfilePictureException;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.minio.errors.ErrorResponseException;
import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.lang.reflect.Field;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.util.ReflectionUtils;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every exception from a controller into an {@link ErrorResponse}.
 *
 * <p>The base class maps the exceptions of Spring MVC, such as an unreadable body or an unknown
 * path, to their proper status. Only what remains is an unexpected error and becomes a 500.
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  /** Standard SQL code, the same in PostgreSQL and H2. */
  private static final String UNIQUE_VIOLATION = "23505";

  /** Leaves these to Spring Security, which decides between 401 and 403. */
  @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
  public void rethrowSecurityException(RuntimeException ex) {
    throw ex;
  }

  /** Answers with 409 for a value that another user already has. */
  @ExceptionHandler(DuplicateValueException.class)
  public ResponseEntity<Object> handleDuplicate(DuplicateValueException ex, WebRequest request) {
    return respond(ex, HttpStatus.CONFLICT, ex.getMessage(), request);
  }

  /** Answers with 400 when a value is rejected. */
  @ExceptionHandler({InvalidInputException.class, ConstraintViolationException.class})
  public ResponseEntity<Object> handleInvalidInput(RuntimeException ex, WebRequest request) {
    return respond(ex, HttpStatus.BAD_REQUEST, ex.getMessage(), request);
  }

  /**
   * Answers with 409 for a duplicate value and with 400 for other violated constraints. Usually the
   * services notice both earlier and give a better message.
   */
  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<Object> handleViolatedConstraint(
      DataIntegrityViolationException ex, WebRequest request) {
    // The name helps to find the reason and, unlike the message, contains no personal data.
    if (ex.getCause() instanceof org.hibernate.exception.ConstraintViolationException cause) {
      log.warn("Violated constraint: {}", cause.getConstraintName());
    }

    boolean isDuplicate =
        ex.getMostSpecificCause() instanceof SQLException cause
            && UNIQUE_VIOLATION.equals(cause.getSQLState());

    return isDuplicate
        ? respond(ex, HttpStatus.CONFLICT, "A value is already used by another user", request)
        : respond(ex, HttpStatus.BAD_REQUEST, "A value is not allowed", request);
  }

  /** Answers with 400 when an entity turns out to be invalid at the end of the transaction. */
  @ExceptionHandler(TransactionSystemException.class)
  public ResponseEntity<Object> handleFailedTransaction(
      TransactionSystemException ex, WebRequest request) {
    return ex.getRootCause() instanceof ConstraintViolationException
        ? respond(ex, HttpStatus.BAD_REQUEST, "A value is not allowed", request)
        : handleUnexpected(ex, request);
  }

  /** Answers with 400 for an unreadable upload. The base class covers uploads that are too big. */
  @ExceptionHandler(MultipartException.class)
  public ResponseEntity<Object> handleUnreadableUpload(MultipartException ex, WebRequest request) {
    return respond(ex, HttpStatus.BAD_REQUEST, "The upload could not be read", request);
  }

  /** Answers with 404 when a user or group does not exist. */
  @ExceptionHandler(EntityNotFoundException.class)
  public ResponseEntity<Object> handleNotFound(EntityNotFoundException ex, WebRequest request) {
    return respond(ex, HttpStatus.NOT_FOUND, ex.getMessage(), request);
  }

  /** Answers with 404 when the picture does not exist and with 500 when the storage fails. */
  @ExceptionHandler(ProfilePictureException.class)
  public ResponseEntity<Object> handleProfilePicture(
      ProfilePictureException ex, WebRequest request) {
    // MinIO reports every error with the same exception type and tells them apart by a code.
    boolean isMissing =
        ex.getCause() instanceof ErrorResponseException cause
            && "NoSuchKey".equals(cause.errorResponse().code());

    return isMissing
        ? respond(ex, HttpStatus.NOT_FOUND, "Profile picture not found", request)
        : respond(ex, HttpStatus.INTERNAL_SERVER_ERROR, null, request);
  }

  /** Answers with 500 for everything that is not covered above. */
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
      fieldErrors.putIfAbsent(
          requestFieldName(ex.getTarget(), error.getField()), error.getDefaultMessage());
    }

    ErrorResponse body =
        ErrorResponse.of(status, "Validation failed", servletRequest(request))
            .withErrors(fieldErrors);
    return handleExceptionInternal(ex, body, headers, status, request);
  }

  /** The name in the request can differ from the Java field, such as phone_number. */
  private static String requestFieldName(Object target, String fieldName) {
    Field field = target == null ? null : ReflectionUtils.findField(target.getClass(), fieldName);
    JsonProperty property = field == null ? null : field.getAnnotation(JsonProperty.class);
    return property == null ? fieldName : property.value();
  }

  /** Called by the base class for every exception it maps. */
  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    HttpServletRequest servletRequest = servletRequest(request);
    log(ex, status, servletRequest);

    if (!(body instanceof ErrorResponse)) {
      String message = body instanceof ProblemDetail problem ? problem.getDetail() : null;
      body = ErrorResponse.of(status, message, servletRequest);
    }

    // With an explicit type, clients that only accept images or HTML get the error as well.
    HttpHeaders jsonHeaders = new HttpHeaders();
    jsonHeaders.putAll(headers);
    jsonHeaders.setContentType(MediaType.APPLICATION_JSON);
    return super.handleExceptionInternal(ex, body, jsonHeaders, status, request);
  }

  private ResponseEntity<Object> respond(
      Exception ex, HttpStatus status, String message, WebRequest request) {
    ErrorResponse body = ErrorResponse.of(status, message, servletRequest(request));
    return handleExceptionInternal(ex, body, new HttpHeaders(), status, request);
  }

  private static void log(Exception ex, HttpStatusCode status, HttpServletRequest request) {
    if (status.is5xxServerError()) {
      log.error("{} {} failed with {}", request.getMethod(), request.getRequestURI(), status, ex);
    } else {
      // Without the message, which can contain the rejected personal data.
      log.warn(
          "{} {} rejected with {} because of {}",
          request.getMethod(),
          request.getRequestURI(),
          status,
          ex.getClass().getSimpleName());
    }
  }

  private static HttpServletRequest servletRequest(WebRequest request) {
    return ((ServletWebRequest) request).getRequest();
  }
}
