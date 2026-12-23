package com.ase.stammdatenverwaltung;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ase.stammdatenverwaltung.clients.KeycloakClient;
import com.ase.stammdatenverwaltung.entities.Employee;
import com.ase.stammdatenverwaltung.entities.Student;
import com.ase.stammdatenverwaltung.repositories.EmployeeRepository;
import com.ase.stammdatenverwaltung.repositories.StudentRepository;
import com.ase.stammdatenverwaltung.services.MinIOService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Mono;

/**
 * Tests over real HTTP, with the constraints from the migrations. Some errors only appear when the
 * transaction ends or before a request reaches a controller.
 */
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {
      // CI sets the variable to run these tests on PostgreSQL.
      "spring.datasource.url=${SPRING_DATASOURCE_URL:"
          + "jdbc:h2:mem:user-api;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE}",
      "spring.jpa.hibernate.ddl-auto=validate",
      "minio.enabled=true"
    })
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("User API over HTTP")
class UserApiIntegrationTest {

  @LocalServerPort private int port;
  @Autowired private StudentRepository students;
  @Autowired private EmployeeRepository employees;

  @MockitoBean private JwtDecoder jwtDecoder;
  @MockitoBean private KeycloakClient keycloakClient;
  @MockitoBean private MinIOService minIOService;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeEach
  void setUp() {
    Jwt token =
        Jwt.withTokenValue("token")
            .header("alg", "none")
            .subject("admin")
            .claim("groups", List.of("sau-admin"))
            .build();
    when(jwtDecoder.decode("token")).thenReturn(token);
    when(keycloakClient.findUserById(anyString())).thenReturn(Mono.just(List.of()));
    students.save(student("first", "M-1"));
    students.save(student("second", "M-2"));
  }

  @AfterEach
  void cleanUp() {
    students.deleteAll();
    employees.deleteAll();
  }

  private static Student student(String id, String matriculationNumber) {
    return Student.builder()
        .id(id)
        .dateOfBirth(LocalDate.of(2000, 1, 1))
        .matriculationNumber(matriculationNumber)
        .studyStatus(Student.StudyStatus.ENROLLED)
        .build();
  }

  private HttpResponse<String> send(String method, String path, String body)
      throws IOException, InterruptedException {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer token")
            .header("Content-Type", "application/json")
            .method(method, BodyPublishers.ofString(body))
            .build();
    return http.send(request, BodyHandlers.ofString());
  }

  private static String newUser(String field, String value) {
    return """
        {
          "username": "jane.doe@example.com",
          "firstName": "Jane",
          "lastName": "Doe",
          "email": "jane.doe@example.com",
          "dateOfBirth": "2000-01-01",
          "studyStatus": "ENROLLED",
          "department": "IT",
          "fieldChair": "Databases",
          "%s": "%s"
        }"""
        .formatted(field, value);
  }

  private static void expectCommonStructure(HttpResponse<String> response, int status)
      throws IOException {
    assertThat(response.statusCode()).isEqualTo(status);
    JsonNode body = new ObjectMapper().readTree(response.body());
    assertThat(body.fieldNames())
        .toIterable()
        .containsExactly("status", "error", "message", "endpoint", "method", "timestamp");
    assertThat(body.get("status").asInt()).isEqualTo(status);
    assertThat(body.get("endpoint").asText()).startsWith("/api/v1/");
    assertThat(body.get("timestamp").isNumber()).isTrue();
  }

  @Test
  @DisplayName("409 for a value that belongs to another user, which is not logged")
  void duplicateValueReturns409(CapturedOutput output) throws Exception {
    HttpResponse<String> response =
        send("PUT", "/api/v1/users/first", "{\"matriculation_number\": \"M-2\"}");

    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(response.body()).contains("\"status\":409").doesNotContain("M-2");
    assertThat(output).contains("Violated constraint: ").doesNotContain("M-2");
  }

  @ParameterizedTest
  @CsvSource({
    "students, matriculationNumber, M-2",
    "employees, employeeNumber, E-1",
    "lecturers, employeeNumber, E-1"
  })
  @DisplayName("409 for a duplicate value, before an account is created")
  void creatingDuplicateReturns409(String type, String field, String value) throws Exception {
    employees.save(
        Employee.builder()
            .id("employee")
            .dateOfBirth(LocalDate.of(1990, 1, 1))
            .employeeNumber("E-1")
            .build());

    HttpResponse<String> response = send("POST", "/api/v1/users/" + type, newUser(field, value));

    assertThat(response.statusCode()).isEqualTo(409);
    verify(keycloakClient, never()).createUser(any());
  }

  @Test
  @DisplayName("400 for a value that only the entity rejects")
  void lateValidationReturns400() throws Exception {
    HttpResponse<String> response =
        send("PUT", "/api/v1/users/first", "{\"matriculation_number\": \"\"}");

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.body()).contains("\"status\":400");
  }

  static Stream<Arguments> valuesWithLimits() {
    return Stream.of(
        Arguments.of("semester", "21"),
        Arguments.of("cohort", "\"" + "x".repeat(60) + "\""),
        Arguments.of("cohort", "\"A B\""));
  }

  @ParameterizedTest
  @MethodSource("valuesWithLimits")
  @DisplayName("Limits are checked early and name the field")
  void limitsNameTheField(String field, String value) throws Exception {
    HttpResponse<String> update =
        send("PUT", "/api/v1/users/first", "{\"" + field + "\": " + value + "}");
    HttpResponse<String> creation =
        send(
            "POST",
            "/api/v1/users/students",
            newUser("matriculationNumber", "M-3")
                .replaceFirst("}$", ", \"" + field + "\": " + value + "}"));

    for (HttpResponse<String> response : List.of(update, creation)) {
      assertThat(response.statusCode()).isEqualTo(400);
      assertThat(response.body()).contains("\"errors\":{\"" + field + "\":");
    }
    verify(keycloakClient, never()).createUser(any());
  }

  @Test
  @DisplayName("A bug is a 500 that is logged with its cause, not an error of the client")
  void internalErrorsAreNotBlamedOnTheClient(CapturedOutput output) throws Exception {
    when(keycloakClient.findUserById("first"))
        .thenThrow(new IllegalArgumentException("bug at db-host-01"));

    HttpResponse<String> response = send("GET", "/api/v1/users/first", "");

    assertThat(response.statusCode()).isEqualTo(500);
    assertThat(response.body()).doesNotContain("db-host-01");
    assertThat(output).contains("bug at db-host-01");
  }

  @Test
  @DisplayName("The API documentation describes the errors")
  void documentationDescribesErrors() throws Exception {
    JsonNode docs = new ObjectMapper().readTree(send("GET", "/api-docs", "").body());

    JsonNode creation = docs.at("/paths/~1api~1v1~1users~1students/post/responses");
    JsonNode reading = docs.at("/paths/~1api~1v1~1users~1{userId}/get/responses");
    assertThat(creation.at("/409/content/application~1json/schema/$ref").asText())
        .endsWith("/ErrorResponse");
    assertThat(reading.at("/404/content/application~1json/schema/$ref").asText())
        .endsWith("/ErrorResponse");
    assertThat(reading.at("/200/content").toString()).contains("PersonDetailsDTO");
    assertThat(docs.at("/components/schemas/ErrorResponse/properties/message").isMissingNode())
        .isFalse();
    assertThat(
            docs.at("/paths/~1api~1v1~1profile-picture~1{id}/post/responses/413").isMissingNode())
        .isFalse();
  }

  @Test
  @DisplayName("Validation errors use the field names of the request")
  void errorsUseRequestFieldNames() throws Exception {
    HttpResponse<String> response = send("PUT", "/api/v1/users/first", "{\"phone_number\": \"x\"}");

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.body()).contains("\"phone_number\":").doesNotContain("phoneNumber");
  }

  @Test
  @DisplayName("Deleting a user deletes the profile picture")
  void deletingUserDeletesPicture() throws Exception {
    assertThat(send("DELETE", "/api/v1/users/first", "").statusCode()).isEqualTo(204);

    verify(minIOService).deleteProfilePicture("first");
    assertThat(students.existsById("first")).isFalse();
  }

  @Test
  @DisplayName("Problems outside of the controllers do not look like a missing login")
  void errorsOutsideOfControllersKeepTheirStatus() throws Exception {
    expectCommonStructure(send("GET", "/api/v1//users", ""), 400);

    when(jwtDecoder.decode("token")).thenThrow(new AuthenticationServiceException("No keys"));
    expectCommonStructure(send("GET", "/api/v1/users", ""), 500);
  }
}
