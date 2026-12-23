package com.ase.stammdatenverwaltung.clients;

import com.ase.stammdatenverwaltung.config.KeycloakConfigProperties;
import com.ase.stammdatenverwaltung.dto.KeycloakUser;
import com.ase.stammdatenverwaltung.dto.keycloak.CreateUserRequest;
import com.ase.stammdatenverwaltung.dto.keycloak.CreateUserResponse;
import com.ase.stammdatenverwaltung.dto.keycloak.TokenResponse;
import com.ase.stammdatenverwaltung.exceptions.DuplicateValueException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * Client for interacting with the Keycloak administration API. Handles obtaining admin access
 * tokens and fetching user information.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class KeycloakClient {

  private final WebClient webClient;
  private final KeycloakConfigProperties keycloakConfigProperties;
  private String accessToken;
  private Instant tokenExpirationTime;

  /**
   * Creates a new user in Keycloak via the wrapped user API.
   *
   * <p>Temporary workaround: the user API currently returns invalid JSON — an array followed by an
   * "init-password" field. Parsing is handled manually until the endpoint is fixed to return proper
   * JSON.
   */
  public Mono<CreateUserResponse> createUser(CreateUserRequest request) {
    return getAdminAccessToken()
        .flatMap(
            token ->
                webClient
                    .post()
                    .uri(keycloakConfigProperties.getUserApiUrl() + "/v1/user")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(request)
                    .retrieve()
                    .onStatus(
                        HttpStatus.CONFLICT::equals,
                        response ->
                            Mono.error(
                                new DuplicateValueException("Username or email is already used")))
                    .bodyToMono(String.class) // <-- read raw text
                    .mapNotNull(this::parseCreateUserResponseSafe)
                    .doOnSuccess(
                        response ->
                            log.info(
                                "Successfully created user in Keycloak with ID: {}",
                                response != null ? response.getId() : "unknown"))
                    .doOnError(
                        error ->
                            log.error(
                                "Failed to create user in Keycloak for username: {}",
                                request.getUsername(),
                                error)));
  }

  /**
   * Finds a user in Keycloak by their ID. Returns an empty list if the user is not found (404) or
   * if the API call fails. This graceful handling prevents cascading failures when enriching user
   * data from external sources.
   *
   * @param userId The UUID of the user to find.
   * @return A Mono emitting a list of matching users, or empty list on 404 or error.
   */
  public Mono<List<KeycloakUser>> findUserById(String userId) {
    return getAdminAccessToken()
        .flatMap(
            token ->
                webClient
                    .get()
                    .uri(keycloakConfigProperties.getUserApiUrl() + "/v1/user?id=" + userId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .onStatus(
                        status -> status.equals(HttpStatus.NOT_FOUND),
                        response -> {
                          log.debug(
                              "User not found in Keycloak for ID: {} (404 Not Found)", userId);
                          return Mono.empty();
                        })
                    .bodyToMono(String.class)
                    .map(this::parseFindUserByIdResponse)
                    .defaultIfEmpty(Collections.emptyList())
                    .onErrorResume(
                        error -> {
                          log.warn(
                              "Failed to fetch user from Keycloak for ID: {} - returning empty list",
                              userId,
                              error);
                          return Mono.just(Collections.emptyList());
                        })
                    .doOnSuccess(
                        users -> {
                          if (users != null && !users.isEmpty()) {
                            log.info(
                                "Successfully fetched {} user(s) from Keycloak for ID: {}",
                                users.size(),
                                userId);
                          }
                        }))
        .onErrorResume(
            error -> {
              log.warn(
                  "Failed to fetch admin token or complete request for user ID: {} - returning empty list",
                  userId,
                  error);
              return Mono.just(Collections.emptyList());
            });
  }

  private List<KeycloakUser> parseFindUserByIdResponse(String raw) {
    try {
      ObjectMapper mapper = new ObjectMapper();
      return mapper.readValue(raw, new TypeReference<List<KeycloakUser>>() {});
    } catch (Exception e) {
      log.error(
          "Failed to parse Keycloak user find by id response ({})", e.getClass().getSimpleName());
      log.debug("Failed to parse Keycloak user find by id response", e);
      return Collections.emptyList();
    }
  }

  /**
   * Obtains an admin access token from Keycloak using client credentials. The token is cached and
   * reused until it expires.
   *
   * @return A Mono emitting the admin access token string.
   */
  private Mono<String> getAdminAccessToken() {
    if (isTokenValid()) {
      return Mono.just(accessToken);
    }

    String tokenUrl =
        keycloakConfigProperties.getServerUrl()
            + "/realms/"
            + keycloakConfigProperties.getRealm()
            + "/protocol/openid-connect/token";

    MultiValueMap<String, String> formData = new LinkedMultiValueMap<>();
    formData.add("client_id", keycloakConfigProperties.getClientId());
    formData.add("client_secret", keycloakConfigProperties.getClientSecret());
    formData.add("grant_type", keycloakConfigProperties.getGrantType());

    return webClient
        .post()
        .uri(tokenUrl)
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .body(BodyInserters.fromFormData(formData))
        .retrieve()
        .bodyToMono(TokenResponse.class)
        .doOnSuccess(
            tokenResponse -> {
              this.accessToken = tokenResponse.getAccessToken();
              this.tokenExpirationTime =
                  Instant.now()
                      .plus(
                          Duration.ofMinutes(
                              4)); // Assume token is valid for 5 minutes, with a 1-minute buffer
              log.info("Successfully obtained new admin access token.");
            })
        .map(TokenResponse::getAccessToken)
        .doOnError(error -> log.error("Failed to obtain admin access token", error));
  }

  private boolean isTokenValid() {
    return accessToken != null
        && tokenExpirationTime != null
        && Instant.now().isBefore(tokenExpirationTime);
  }

  /**
   * Temporary workaround: safely parse the malformed Keycloak response that returns a JSON array
   * followed by an "init-password" field on a new line. The response format is:
   * [{"id":"...","username":"...",...}] "init-password": "..."
   *
   * <p>TODO: Remove this when the other team's endpoint returns valid JSON.
   */
  private CreateUserResponse parseCreateUserResponseSafe(String raw) {
    try {
      // The response also contains the initial password, so it must not be logged.
      int endOfArray = findMainArrayEnd(raw);
      if (endOfArray <= 0) {
        log.warn("Unexpected Keycloak response format - no array end found");
        return null;
      }

      List<CreateUserResponse> users =
          new ObjectMapper().readValue(raw.substring(0, endOfArray + 1), new TypeReference<>() {});
      if (users.isEmpty()) {
        log.warn("Keycloak response contained empty array");
        return null;
      }

      return users.getFirst();
    } catch (Exception e) {
      log.error(
          "Failed to parse Keycloak user creation response ({})", e.getClass().getSimpleName());
      return null;
    }
  }

  /**
   * Finds the end of the main JSON array by looking for the pattern: ] "init-password"
   *
   * @param raw The full response string
   * @return The index of the closing bracket of the main array, or -1 if not found
   */
  private int findMainArrayEnd(String raw) {
    // Look for "init-password" in the response
    int initPasswordPos = raw.indexOf("\"init-password\"");
    if (initPasswordPos == -1) {
      // If there's no init-password, just find the last ]
      return raw.lastIndexOf("]");
    }

    // Find the last ] before "init-password"
    int pos = initPasswordPos - 1;
    while (pos >= 0) {
      char c = raw.charAt(pos);
      if (c == ']') {
        return pos;
      }
      if (!Character.isWhitespace(c) && c != '\n' && c != '\r') {
        // Found non-whitespace before ], something is wrong
        break;
      }
      pos--;
    }

    return -1;
  }
}
