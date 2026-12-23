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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ase.stammdatenverwaltung.config.JwtConfigurationValidator;
import com.ase.stammdatenverwaltung.config.SecurityConfig;
import com.ase.stammdatenverwaltung.exceptions.InvalidInputException;
import com.ase.stammdatenverwaltung.security.JwtAuthConverter;
import com.ase.stammdatenverwaltung.services.BitfrostNotificationService;
import com.ase.stammdatenverwaltung.services.EmployeeService;
import com.ase.stammdatenverwaltung.services.LecturerService;
import com.ase.stammdatenverwaltung.services.PersonService;
import com.ase.stammdatenverwaltung.services.StudentService;
import jakarta.persistence.EntityNotFoundException;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Error responses with the real security configuration, including method security. */
@WebMvcTest(UserController.class)
@Import(SecurityConfig.class)
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("Error responses")
class ErrorResponseTest {

  private static final String USERS = "/api/v1/users";
  private static final String VALID_STUDENT =
      """
      {
        "username": "jane.doe@example.com",
        "firstName": "Jane",
        "lastName": "Doe",
        "email": "jane.doe@example.com",
        "dateOfBirth": "2000-01-01",
        "address": "Example Street 1",
        "phoneNumber": "+49 123 456789",
        "matriculationNumber": "S1",
        "studyStatus": "ENROLLED"
      }
      """;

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

  private static void expectCommonStructure(ResultActions result, int status) throws Exception {
    result
        .andExpect(status().is(status))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$.status").value(status))
        .andExpect(jsonPath("$.error").isNotEmpty())
        .andExpect(jsonPath("$.message").isNotEmpty())
        .andExpect(jsonPath("$.endpoint").isNotEmpty())
        .andExpect(jsonPath("$.method").isNotEmpty())
        .andExpect(jsonPath("$.timestamp").isNumber());
  }

  @Test
  @DisplayName("Every error has the same structure")
  void everyErrorHasTheSameStructure() throws Exception {
    RequestPostProcessor admin = userWithRoles("sau-admin");
    when(jwtDecoder.decode("invalid")).thenThrow(new BadJwtException("Malformed token"));
    when(personService.findById("missing", true))
        .thenThrow(new EntityNotFoundException("Person not found"));
    when(personService.updatePartial(anyString(), any()))
        .thenThrow(new InvalidInputException("Unknown study status"));
    when(studentService.create(any())).thenThrow(new IllegalStateException("Keycloak failed"));

    expectCommonStructure(mockMvc.perform(get(USERS)), 401);
    expectCommonStructure(
        mockMvc
            .perform(get(USERS).header("Authorization", "Bearer invalid"))
            .andExpect(header().string("WWW-Authenticate", containsString("invalid_token"))),
        401);
    expectCommonStructure(mockMvc.perform(get(USERS).with(userWithRoles("other"))), 403);
    expectCommonStructure(mockMvc.perform(get(USERS + "/missing").with(admin)), 404);
    expectCommonStructure(
        mockMvc
            .perform(
                put(USERS + "/42")
                    .with(admin)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"study_status\": \"unknown\"}"))
            .andExpect(jsonPath("$.message").value("Unknown study status")),
        400);
    expectCommonStructure(
        mockMvc.perform(
            post(USERS + "/students")
                .with(admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content(VALID_STUDENT)),
        500);
  }

  @Test
  @DisplayName("Clients that do not ask for JSON get the same status, without details")
  void otherAcceptHeadersKeepTheStatus() throws Exception {
    when(personService.findById("missing", true))
        .thenThrow(new EntityNotFoundException("Person not found"));
    when(personService.findById("broken", true))
        .thenThrow(new IllegalStateException("connection to db-host-01 failed"));

    for (MediaType type : List.of(MediaType.TEXT_HTML, MediaType.IMAGE_PNG)) {
      RequestPostProcessor admin = userWithRoles("sau-admin");
      expectCommonStructure(mockMvc.perform(get(USERS + "/missing").with(admin).accept(type)), 404);
      expectCommonStructure(
          mockMvc
              .perform(get(USERS + "/broken").with(admin).accept(type))
              .andExpect(content().string(not(containsString("db-host-01")))),
          500);
    }
  }

  @Test
  @DisplayName("Rejected personal data does not appear in the log")
  void rejectedInputIsNotLogged(CapturedOutput output) throws Exception {
    mockMvc
        .perform(
            put(USERS + "/42")
                .with(userWithRoles("sau-admin"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phone_number\": \"private-phone\"}"))
        .andExpect(status().isBadRequest());
    mockMvc
        .perform(
            put(USERS + "/42")
                .with(userWithRoles("sau-admin"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"date_of_birth\": \"private-date\"}"))
        .andExpect(status().isBadRequest());

    assertThat(output).contains("rejected with 400").doesNotContain("private-phone");
    assertThat(output).doesNotContain("private-date");
  }

  @Test
  @DisplayName("400 for a date of birth that is not in the past")
  void currentDateOfBirthReturns400() throws Exception {
    mockMvc
        .perform(
            put(USERS + "/42")
                .with(userWithRoles("sau-admin"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"date_of_birth\": \"" + LocalDate.now() + "\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors.date_of_birth").isNotEmpty());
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
