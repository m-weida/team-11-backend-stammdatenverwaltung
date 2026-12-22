package com.ase.stammdatenverwaltung.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ase.stammdatenverwaltung.config.JwtConfigurationValidator;
import com.ase.stammdatenverwaltung.config.SecurityConfig;
import com.ase.stammdatenverwaltung.security.JwtAuthConverter;
import com.ase.stammdatenverwaltung.services.BitfrostNotificationService;
import com.ase.stammdatenverwaltung.services.EmployeeService;
import com.ase.stammdatenverwaltung.services.LecturerService;
import com.ase.stammdatenverwaltung.services.PersonService;
import com.ase.stammdatenverwaltung.services.StudentService;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Error responses with the real security configuration, including method security. */
@WebMvcTest(UserController.class)
@Import(SecurityConfig.class)
@DisplayName("Error responses")
class ErrorResponseTest {

  private static final String USERS = "/api/v1/users";

  @Autowired private MockMvc mockMvc;

  // Replaces the bean that @PreAuthorize refers to as @personService.
  @MockitoBean(name = "personService")
  private PersonService personService;

  @MockitoBean private StudentService studentService;
  @MockitoBean private EmployeeService employeeService;
  @MockitoBean private LecturerService lecturerService;
  @MockitoBean private BitfrostNotificationService bitfrostNotificationService;
  @MockitoBean private JwtConfigurationValidator jwtConfigurationValidator;
  @MockitoBean private JwtDecoder jwtDecoder;

  private static RequestPostProcessor userWithRoles(String... roles) {
    return jwt()
        .jwt(token -> token.claim("groups", List.of(roles)))
        .authorities(new JwtAuthConverter());
  }

  @Test
  @DisplayName("401 without a token")
  void missingTokenReturns401() throws Exception {
    mockMvc.perform(get(USERS)).andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("403 when the role is missing, from the access denied handler")
  void missingRoleReturns403() throws Exception {
    mockMvc
        .perform(get(USERS).with(userWithRoles("some-other-role")))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error").value("Forbidden"))
        .andExpect(jsonPath("$.message").value(containsString("insufficient permissions")));

    verifyNoInteractions(personService);
  }

  @Test
  @DisplayName("403 when the permission check for the user type fails")
  void deniedUserTypeReturns403() throws Exception {
    when(personService.canAccessUser("42", "Delete")).thenReturn(false);

    mockMvc
        .perform(delete(USERS + "/42").with(userWithRoles("some-other-role")))
        .andExpect(status().isForbidden());

    verify(personService).canAccessUser("42", "Delete");
  }

  @Test
  @DisplayName("400 that names the invalid fields")
  void invalidBodyReturns400() throws Exception {
    mockMvc
        .perform(
            post(USERS + "/students")
                .with(userWithRoles("sau-admin"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"semester\": -1}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.semester").isNotEmpty())
        .andExpect(jsonPath("$.errors.username").isNotEmpty());

    verifyNoInteractions(studentService);
  }

  @Test
  @DisplayName("400 for malformed JSON, without parser details")
  void malformedJsonReturns400() throws Exception {
    mockMvc
        .perform(
            post(USERS + "/students")
                .with(userWithRoles("sau-admin"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{not json"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(not(containsString("jackson"))));
  }

  @Test
  @DisplayName("400 for a parameter of the wrong type")
  void wrongParameterTypeReturns400() throws Exception {
    mockMvc
        .perform(get(USERS).param("withDetails", "maybe").with(userWithRoles("sau-admin")))
        .andExpect(status().isBadRequest());
  }

  @Test
  @DisplayName("404, 405 and 415 for requests that match no endpoint")
  void unmatchedRequestsKeepTheirStatus() throws Exception {
    RequestPostProcessor admin = userWithRoles("sau-admin");

    mockMvc.perform(get("/api/v1/unknown").with(admin)).andExpect(status().isNotFound());
    mockMvc.perform(patch(USERS).with(admin)).andExpect(status().isMethodNotAllowed());
    mockMvc
        .perform(
            post(USERS + "/students").with(admin).contentType(MediaType.TEXT_PLAIN).content("x"))
        .andExpect(status().isUnsupportedMediaType());
  }

  @Test
  @DisplayName("500 for unexpected errors, without internal details")
  void unexpectedErrorHidesDetails() throws Exception {
    doThrow(new IllegalStateException("connection to db-host-01 failed"))
        .when(personService)
        .deleteById(anyString());

    String body =
        mockMvc
            .perform(delete(USERS + "/42").with(userWithRoles("sau-admin")))
            .andExpect(status().isInternalServerError())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(body).doesNotContain("db-host-01").doesNotContain("IllegalStateException");
  }

  @Test
  @DisplayName("Successful requests still work")
  void allowedRequestSucceeds() throws Exception {
    when(personService.findAll(anyBoolean(), any()))
        .thenReturn(reactor.core.publisher.Flux.empty());

    mockMvc.perform(get(USERS).with(userWithRoles("sau-admin"))).andExpect(status().isOk());
  }
}
