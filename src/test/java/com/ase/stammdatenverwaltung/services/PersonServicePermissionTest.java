package com.ase.stammdatenverwaltung.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.ase.stammdatenverwaltung.entities.Employee;
import com.ase.stammdatenverwaltung.entities.Lecturer;
import com.ase.stammdatenverwaltung.entities.Person;
import com.ase.stammdatenverwaltung.entities.Student;
import com.ase.stammdatenverwaltung.repositories.PersonRepository;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

@ExtendWith(MockitoExtension.class)
@DisplayName("Permissions per user type")
class PersonServicePermissionTest {

  private static final String ID = "42";
  private static final List<String> TYPES = List.of("Student", "Employee", "Lecturer");

  @Mock private PersonRepository personRepository;
  @InjectMocks private PersonService personService;

  @AfterEach
  void clearAuthentication() {
    SecurityContextHolder.clearContext();
  }

  static Stream<Arguments> everyPersonWithEveryRole() {
    List<Person> persons = List.of(new Student(), new Employee(), new Lecturer());
    return persons.stream()
        .flatMap(person -> TYPES.stream().map(roleType -> Arguments.of(person, roleType)));
  }

  @ParameterizedTest(name = "role for {1}")
  @MethodSource("everyPersonWithEveryRole")
  @DisplayName("Only the role for exactly this user type grants access")
  void onlyTheMatchingRoleGrantsAccess(Person person, String roleType) {
    when(personRepository.findById(ID)).thenReturn(Optional.of(person));
    authenticateWithRole("Area-3.Team-11.Write." + roleType);

    boolean isMatchingType = person.getClass().getSimpleName().equals(roleType);

    assertThat(personService.canAccessUser(ID, "Write")).isEqualTo(isMatchingType);
    assertThat(personService.canAccessUser(ID, "Delete")).isFalse();
  }

  @Test
  @DisplayName("No access to unknown users")
  void unknownUserIsDenied() {
    when(personRepository.findById(ID)).thenReturn(Optional.empty());
    authenticateWithRole("Area-3.Team-11.Write.Student");

    assertThat(personService.canAccessUser(ID, "Write")).isFalse();
  }

  private static void authenticateWithRole(String role) {
    Jwt token =
        Jwt.withTokenValue("token").header("alg", "none").claim("groups", List.of(role)).build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
  }
}
