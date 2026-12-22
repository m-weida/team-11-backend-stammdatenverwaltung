package com.ase.stammdatenverwaltung.controllers;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ase.stammdatenverwaltung.config.JwtConfigurationValidator;
import com.ase.stammdatenverwaltung.config.SecurityConfig;
import com.ase.stammdatenverwaltung.dto.ProfilePictureData;
import com.ase.stammdatenverwaltung.security.JwtAuthConverter;
import com.ase.stammdatenverwaltung.services.MinIOService;
import com.ase.stammdatenverwaltung.services.PersonService;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Profile pictures follow the same permissions as the user they belong to. */
@WebMvcTest(MinIOController.class)
@Import(SecurityConfig.class)
@TestPropertySource(properties = "minio.enabled=true")
@DisplayName("Profile picture permissions")
class ProfilePicturePermissionTest {

  private static final String PICTURE = "/api/v1/profile-picture/lecturer-1";
  private static final MockMultipartFile FILE =
      new MockMultipartFile("file", "picture.png", "image/png", new byte[] {1});

  @Autowired private MockMvc mockMvc;

  @MockitoBean(name = "personService")
  private PersonService personService;

  @MockitoBean private MinIOService minIOService;
  @MockitoBean private JwtConfigurationValidator jwtConfigurationValidator;
  @MockitoBean private JwtDecoder jwtDecoder;

  private static RequestPostProcessor userWithRoles(String... roles) {
    return jwt()
        .jwt(token -> token.claim("groups", List.of(roles)))
        .authorities(new JwtAuthConverter());
  }

  @Test
  @DisplayName("A role for another user type does not grant access")
  void roleForAnotherTypeIsDenied() throws Exception {
    RequestPostProcessor studentRoles =
        userWithRoles("Area-3.Team-11.Read.Student", "Area-3.Team-11.Write.Student");

    mockMvc.perform(get(PICTURE).with(studentRoles)).andExpect(status().isForbidden());
    mockMvc
        .perform(multipart(PICTURE).file(FILE).with(studentRoles))
        .andExpect(status().isForbidden());
    mockMvc.perform(delete(PICTURE).with(studentRoles)).andExpect(status().isForbidden());

    verifyNoInteractions(minIOService);
  }

  @Test
  @DisplayName("The permission for this user grants access")
  void matchingPermissionIsAllowed() throws Exception {
    RequestPostProcessor user = userWithRoles("some-role");
    when(personService.canAccessUser("lecturer-1", "Read")).thenReturn(true);
    when(personService.canAccessUser("lecturer-1", "Write")).thenReturn(true);
    when(minIOService.getProfilePicture("lecturer-1"))
        .thenReturn(new ProfilePictureData(new byte[] {1}, "image/png"));

    mockMvc.perform(get(PICTURE).with(user)).andExpect(status().isOk());
    mockMvc.perform(multipart(PICTURE).file(FILE).with(user)).andExpect(status().isCreated());
    mockMvc.perform(delete(PICTURE).with(user)).andExpect(status().isNoContent());

    verify(minIOService).setProfilePicture(eq("lecturer-1"), any(), eq("image/png"));
    verify(minIOService).deleteProfilePicture("lecturer-1");
  }

  @Test
  @DisplayName("400 for an unreadable upload")
  void malformedUploadReturns400() throws Exception {
    mockMvc
        .perform(post(PICTURE).with(userWithRoles("sau-admin")).contentType("multipart/form-data"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400));
  }
}
