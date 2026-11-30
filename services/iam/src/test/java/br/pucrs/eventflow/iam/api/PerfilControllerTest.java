package br.pucrs.eventflow.iam.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.pucrs.eventflow.iam.application.UsuarioService;
import br.pucrs.eventflow.iam.domain.Usuario;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * How {@code GET /api/iam/me} maps the claims of the token. Token validation itself (signature,
 * issuer, expiration) is covered by PerfilIT, with real tokens.
 */
@WebMvcTest(
    controllers = PerfilController.class,
    properties = {
      "KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
      "KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs"
    })
class PerfilControllerTest {

  private static final UUID KEYCLOAK_ID = UUID.randomUUID();

  @Autowired private MockMvc mvc;

  @MockitoBean private UsuarioService usuarioService;

  @Test
  void returnsTheProfileWithThePlatformRolesOfTheToken() throws Exception {
    Usuario usuario =
        Usuario.create(
            KEYCLOAK_ID, "Ana Souza", "ana@example.com", Instant.parse("2026-11-30T12:00:00Z"));
    when(usuarioService.syncProfile(KEYCLOAK_ID, "Ana Souza", "ana@example.com"))
        .thenReturn(usuario);

    mvc.perform(
            get("/api/iam/me")
                .with(
                    jwt()
                        .jwt(
                            token ->
                                token
                                    .subject(KEYCLOAK_ID.toString())
                                    .claim("name", "Ana Souza")
                                    .claim("email", "ana@example.com")
                                    .claim(
                                        "realm_access",
                                        Map.of(
                                            "roles",
                                            List.of(
                                                "offline_access",
                                                "default-roles-eventflow",
                                                "CLIENTE"))))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.id").value(usuario.id().toString()))
        .andExpect(jsonPath("$.nome").value("Ana Souza"))
        .andExpect(jsonPath("$.email").value("ana@example.com"))
        .andExpect(jsonPath("$.estado").value("ATIVO"))
        .andExpect(jsonPath("$.papeis.length()").value(1))
        .andExpect(jsonPath("$.papeis[0]").value("CLIENTE"))
        .andExpect(jsonPath("$.criadoEm").value("2026-11-30T12:00:00Z"));
  }

  @Test
  void usesTheUsernameWhenTheTokenHasNoName() throws Exception {
    when(usuarioService.syncProfile(any(), any(), any()))
        .thenReturn(
            Usuario.create(KEYCLOAK_ID, "ana@example.com", "ana@example.com", Instant.now()));

    mvc.perform(
            get("/api/iam/me")
                .with(
                    jwt()
                        .jwt(
                            token ->
                                token
                                    .subject(KEYCLOAK_ID.toString())
                                    .claim("preferred_username", "ana@example.com")
                                    .claim("email", "ana@example.com"))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.papeis").isEmpty());

    verify(usuarioService).syncProfile(KEYCLOAK_ID, "ana@example.com", "ana@example.com");
  }

  @Test
  void tokenWithNonUuidSubjectIsUnauthorized() throws Exception {
    mvc.perform(
            get("/api/iam/me")
                .with(
                    jwt()
                        .jwt(
                            token ->
                                token
                                    .subject("service-account-eventflow-iam")
                                    .claim("email", "ana@example.com"))))
        .andExpect(status().isUnauthorized());

    verify(usuarioService, never()).syncProfile(any(), any(), any());
  }

  @Test
  void tokenWithoutEmailIsUnauthorized() throws Exception {
    mvc.perform(
            get("/api/iam/me")
                .with(
                    jwt()
                        .jwt(
                            token ->
                                token.subject(KEYCLOAK_ID.toString()).claim("name", "Ana Souza"))))
        .andExpect(status().isUnauthorized());

    verify(usuarioService, never()).syncProfile(any(), any(), any());
  }

  @Test
  void requestWithoutTokenIsUnauthorized() throws Exception {
    mvc.perform(get("/api/iam/me")).andExpect(status().isUnauthorized());

    verify(usuarioService, never()).syncProfile(any(), any(), any());
  }
}
