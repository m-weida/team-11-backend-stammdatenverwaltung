package com.ase.stammdatenverwaltung.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.ase.stammdatenverwaltung.repositories.EmployeeRepository;
import com.ase.stammdatenverwaltung.repositories.LecturerRepository;
import com.ase.stammdatenverwaltung.repositories.StudentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Profile;

@DataJpaTest
@DisplayName("Sample data")
class DataInitializerTest {

  @Autowired private StudentRepository students;
  @Autowired private EmployeeRepository employees;
  @Autowired private LecturerRepository lecturers;

  @Test
  @DisplayName("Is created once and needs no other service")
  void createsSampleDataOnce() throws Exception {
    DataInitializer initializer = new DataInitializer(students, lecturers, employees);

    initializer.run();
    initializer.run();

    assertThat(students.count()).isEqualTo(61);
    assertThat(lecturers.count()).isEqualTo(5);
    // Lecturers are employees as well.
    assertThat(employees.count()).isEqualTo(4 + 5);
  }

  @Test
  @DisplayName("Is limited to the development profile")
  void existsOnlyInDevelopment() {
    assertThat(DataInitializer.class.getAnnotation(Profile.class).value()).containsExactly("dev");
  }
}
