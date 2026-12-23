package com.ase.stammdatenverwaltung.config;

import com.ase.stammdatenverwaltung.dto.ErrorResponse;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.web.servlet.error.DefaultErrorAttributes;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;

/**
 * Gives errors that happen before a request reaches a controller the structure of {@link
 * ErrorResponse}, such as a malformed path or an unreachable Keycloak server.
 */
@Component
@RequiredArgsConstructor
public class ErrorResponseAttributes extends DefaultErrorAttributes {

  private final ObjectMapper objectMapper;

  @Override
  public Map<String, Object> getErrorAttributes(WebRequest request, ErrorAttributeOptions options) {
    Map<String, Object> defaults = super.getErrorAttributes(request, options);
    String error = String.valueOf(defaults.get("error"));

    ErrorResponse response =
        new ErrorResponse(
            (int) defaults.get("status"),
            error,
            error,
            null,
            String.valueOf(defaults.get("path")),
            ((ServletWebRequest) request).getRequest().getMethod(),
            System.currentTimeMillis());
    return objectMapper.convertValue(response, new TypeReference<>() {});
  }
}
