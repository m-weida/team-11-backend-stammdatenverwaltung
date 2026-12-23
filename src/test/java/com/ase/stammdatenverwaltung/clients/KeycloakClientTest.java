package com.ase.stammdatenverwaltung.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ase.stammdatenverwaltung.config.KeycloakConfigProperties;
import com.ase.stammdatenverwaltung.dto.keycloak.CreateUserRequest;
import com.ase.stammdatenverwaltung.dto.keycloak.CreateUserResponse;
import com.ase.stammdatenverwaltung.exceptions.DuplicateValueException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.web.reactive.function.client.WebClient;

@ExtendWith(OutputCaptureExtension.class)
@DisplayName("KeycloakClient")
class KeycloakClientTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);

  private HttpServer server;
  private KeycloakClient client;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    server.start();
    String url = "http://localhost:" + server.getAddress().getPort();

    KeycloakConfigProperties properties = new KeycloakConfigProperties();
    properties.setServerUrl(url);
    properties.setRealm("test");
    properties.setClientId("client");
    properties.setClientSecret("secret");
    properties.setGrantType("client_credentials");
    properties.setUserApiUrl(url + "/userapi");
    client = new KeycloakClient(WebClient.create(), properties);

    respond(
        "/realms/test/protocol/openid-connect/token",
        "application/json",
        "{\"access_token\": \"token\"}");
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  private void respond(String path, String contentType, String body) {
    server.createContext(
        path,
        exchange -> {
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", contentType);
          exchange.sendResponseHeaders(200, bytes.length);
          try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
          }
        });
  }

  @Test
  @DisplayName("Creates a user on the configured server and never logs the initial password")
  void createsUserWithoutLoggingThePassword(CapturedOutput output) {
    respond(
        "/userapi/v1/user",
        "text/plain",
        "[{\"id\": \"42\", \"username\": \"jdoe\"}]\n\"init-password\": \"top-secret\"");

    CreateUserResponse response =
        client.createUser(CreateUserRequest.builder().username("jdoe").build()).block(TIMEOUT);

    assertThat(response).isNotNull();
    assertThat(response.getId()).isEqualTo("42");
    assertThat(output).doesNotContain("top-secret");
  }

  @Test
  @DisplayName("Does not log the password of an unexpected response either")
  void unexpectedResponseIsNotLogged(CapturedOutput output) {
    respond("/userapi/v1/user", "text/plain", "error \"init-password\": \"top-secret\"");

    client.createUser(CreateUserRequest.builder().username("jdoe").build()).block(TIMEOUT);

    assertThat(output).doesNotContain("top-secret");
  }

  @Test
  @DisplayName("An empty answer means that the user is unknown")
  void emptyAnswerReturnsNoUsers() {
    respond("/userapi/v1/user", "application/json", "");

    assertThat(client.findUserById("42").block(TIMEOUT)).isEmpty();
  }

  @Test
  @DisplayName("Reports a username that is already taken")
  void takenUsernameIsADuplicate() {
    server.createContext(
        "/userapi/v1/user",
        exchange -> {
          exchange.sendResponseHeaders(409, -1);
          exchange.close();
        });
    CreateUserRequest request = CreateUserRequest.builder().username("jdoe").build();

    assertThatThrownBy(() -> client.createUser(request).block(TIMEOUT))
        .isInstanceOf(DuplicateValueException.class);
  }
}
