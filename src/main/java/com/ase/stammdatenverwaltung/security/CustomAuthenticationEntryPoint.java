package com.ase.stammdatenverwaltung.security;

import com.ase.stammdatenverwaltung.dto.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;

/**
 * Custom authentication entry point to log 401 (Unauthorized) responses at the filter level.
 *
 * <p>This is called when an unauthenticated user tries to access a protected resource. It logs:
 *
 * <ul>
 *   <li>The endpoint that was attempted
 *   <li>The HTTP method used
 *   <li>The authentication exception type and message
 *   <li>Timestamp of the failure
 * </ul>
 *
 * <p>This handler captures 401 responses earlier in the filter chain than @ControllerAdvice,
 * ensuring all unauthorized access attempts are logged consistently.
 */
@Slf4j
public class CustomAuthenticationEntryPoint implements AuthenticationEntryPoint {

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final AuthenticationEntryPoint bearerTokenEntryPoint =
      new BearerTokenAuthenticationEntryPoint();

  /**
   * Handles authentication entry point and logs the unauthorized request.
   *
   * <p>Called by Spring Security filters when an AuthenticationException is thrown and the user is
   * not authenticated.
   *
   * @param request the HTTP request
   * @param response the HTTP response
   * @param authException the authentication exception
   * @throws IOException if response writing fails
   * @throws ServletException if servlet error occurs
   */
  @Override
  public void commence(
      HttpServletRequest request,
      HttpServletResponse response,
      AuthenticationException authException)
      throws IOException, ServletException {

    String requestUri = request.getRequestURI();
    String method = request.getMethod();
    String queryString = request.getQueryString();
    String remoteAddr = request.getRemoteAddr();
    String userAgent = request.getHeader("User-Agent");
    String authHeader = request.getHeader("Authorization");

    log.warn(
        "Unauthorized access attempt (401) to endpoint: {} {} | Exception: {} | Message: '{}'",
        method,
        requestUri,
        authException.getClass().getSimpleName(),
        authException.getMessage());

    log.debug(
        "401 Request details - Remote IP: {} | Query: {} | User-Agent: {} | Has Auth Header: {}",
        remoteAddr,
        queryString != null ? queryString : "none",
        userAgent,
        authHeader != null);

    if (authException.getCause() != null) {
      log.debug(
          "401 Exception cause: {}",
          authException.getCause().getMessage(),
          authException.getCause());
    }

    // Sets the status and the WWW-Authenticate header, which tells clients what is wrong.
    bearerTokenEntryPoint.commence(request, response, authException);

    ErrorResponse body =
        ErrorResponse.of(
            HttpStatusCode.valueOf(response.getStatus()),
            "Authentication is required to access this resource",
            request);
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.getWriter().write(objectMapper.writeValueAsString(body));
  }
}
