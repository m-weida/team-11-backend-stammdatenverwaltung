package com.ase.stammdatenverwaltung;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ase.stammdatenverwaltung.clients.KeycloakClient;
import com.ase.stammdatenverwaltung.entities.Student;
import com.ase.stammdatenverwaltung.repositories.StudentRepository;
import com.ase.stammdatenverwaltung.services.MinIOService;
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

  @Test
  @DisplayName("409 for a value that belongs to another user, which is not logged")
  void duplicateValueReturns409(CapturedOutput output) throws Exception {
    HttpResponse<String> response =
        send("PUT", "/api/v1/users/first", "{\"matriculation_number\": \"M-2\"}");

    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(response.body()).contains("\"status\":409").doesNotContain("M-2");
    assertThat(output).doesNotContain("M-2");
  }

  static Stream<String> lateRejectedValues() {
    return Stream.of(
        "{\"semester\": 21}",
        "{\"matriculation_number\": \"\"}",
        "{\"cohort\": \"" + "x".repeat(60) + "\"}");
  }

  @ParameterizedTest
  @MethodSource("lateRejectedValues")
  @DisplayName("400 for values that only the entity or the database rejects")
  void lateValidationReturns400(String body) throws Exception {
    HttpResponse<String> response = send("PUT", "/api/v1/users/first", body);

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.body()).contains("\"status\":400");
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
    assertThat(send("GET", "/api/v1//users", "").statusCode()).isEqualTo(400);

    when(jwtDecoder.decode("token")).thenThrow(new AuthenticationServiceException("No keys"));
    assertThat(send("GET", "/api/v1/users", "").statusCode()).isEqualTo(500);
  }
}
