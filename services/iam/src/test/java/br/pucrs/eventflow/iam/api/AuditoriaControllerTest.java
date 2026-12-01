package br.pucrs.eventflow.iam.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.pucrs.eventflow.iam.application.AuditoriaFiltro;
import br.pucrs.eventflow.iam.application.AuditoriaService;
import br.pucrs.eventflow.iam.application.Pagina;
import br.pucrs.eventflow.iam.application.RegistroAuditoria;
import br.pucrs.eventflow.iam.config.SecurityConfig;
import br.pucrs.eventflow.iam.domain.TipoAuditoria;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * {@code GET /api/iam/admin/auditoria}: access by role, parameters and the format of the page. The
 * search itself is covered by AuditoriaPersistenceIT, and the whole flow by AuditoriaKeycloakIT.
 */
@WebMvcTest(
    controllers = AuditoriaController.class,
    properties = {
      "KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
      "KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs"
    })
@Import(SecurityConfig.class)
class AuditoriaControllerTest {

  private static final String PATH = "/api/iam/admin/auditoria";
  private static final UUID ID = UUID.randomUUID();
  private static final UUID CONTA = UUID.randomUUID();

  @Autowired private MockMvc mvc;

  @MockitoBean private AuditoriaService auditoriaService;

  @Test
  void withoutTokenAnswers401() throws Exception {
    mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
    verify(auditoriaService, never()).search(any(), anyInt(), anyInt());
  }

  @Test
  void clientWithoutAdminRoleAnswers403() throws Exception {
    mvc.perform(get(PATH).with(withRoles("CLIENTE"))).andExpect(status().isForbidden());
    verify(auditoriaService, never()).search(any(), anyInt(), anyInt());
  }

  @Test
  void adminGetsTheFirstPageWithDefaults() throws Exception {
    RegistroAuditoria registro =
        new RegistroAuditoria(
            ID,
            TipoAuditoria.FALHA_LOGIN,
            Instant.parse("2026-11-30T12:00:00.123Z"),
            "172.17.0.1",
            null,
            CONTA,
            "ana@example.com",
            Map.of("erro", "invalid_user_credentials"));
    when(auditoriaService.search(new AuditoriaFiltro(null, null, null, null), 0, 20))
        .thenReturn(new Pagina<>(List.of(registro), 1, 0, 20));

    mvc.perform(get(PATH).with(withRoles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.page").value(0))
        .andExpect(jsonPath("$.size").value(20))
        .andExpect(jsonPath("$.totalPages").value(1))
        .andExpect(jsonPath("$.itens[0].id").value(ID.toString()))
        .andExpect(jsonPath("$.itens[0].tipo").value("FALHA_LOGIN"))
        .andExpect(jsonPath("$.itens[0].ocorridoEm").value("2026-11-30T12:00:00.123Z"))
        .andExpect(jsonPath("$.itens[0].ip").value("172.17.0.1"))
        .andExpect(jsonPath("$.itens[0].keycloakId").value(CONTA.toString()))
        .andExpect(jsonPath("$.itens[0].email").value("ana@example.com"))
        .andExpect(jsonPath("$.itens[0].detalhes.erro").value("invalid_user_credentials"));
  }

  @Test
  void filtersArePassedToTheSearch() throws Exception {
    AuditoriaFiltro filtro =
        new AuditoriaFiltro(
            "ana@example.com",
            TipoAuditoria.BLOQUEIO,
            Instant.parse("2026-11-30T03:00:00Z"),
            Instant.parse("2026-12-01T03:00:00Z"));
    when(auditoriaService.search(filtro, 2, 50)).thenReturn(new Pagina<>(List.of(), 0, 2, 50));

    mvc.perform(
            get(PATH)
                .param("usuario", "ana@example.com")
                .param("tipo", "BLOQUEIO")
                .param("de", "2026-11-30T00:00:00-03:00")
                .param("ate", "2026-12-01T00:00:00-03:00")
                .param("page", "2")
                .param("size", "50")
                .with(withRoles("ADMIN")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.page").value(2));
    verify(auditoriaService).search(eq(filtro), eq(2), eq(50));
  }

  @Test
  void invalidParametersAnswer400() throws Exception {
    // doThrow does not call the mock while stubbing, unlike when(), whose matchers yield 0.
    doThrow(new IllegalArgumentException("page must not be negative"))
        .when(auditoriaService)
        .search(any(), eq(-1), anyInt());
    doThrow(new IllegalArgumentException("size must be between 1 and 100"))
        .when(auditoriaService)
        .search(any(), anyInt(), eq(0));
    doThrow(new IllegalArgumentException("size must be between 1 and 100"))
        .when(auditoriaService)
        .search(any(), anyInt(), eq(101));

    expectBadRequest("tipo", "SENHA");
    expectBadRequest("de", "ontem");
    expectBadRequest("ate", "2026-12-01");
    expectBadRequest("page", "x");
    expectBadRequest("page", "-1");
    expectBadRequest("size", "0");
    expectBadRequest("size", "101");
    mvc.perform(
            get(PATH)
                .param("de", "2026-12-02T00:00:00Z")
                .param("ate", "2026-12-01T00:00:00Z")
                .with(withRoles("ADMIN")))
        .andExpect(status().isBadRequest());
  }

  private void expectBadRequest(String name, String value) throws Exception {
    mvc.perform(get(PATH).param(name, value).with(withRoles("ADMIN")))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.status").value(400));
  }

  /**
   * A token with the realm roles and the authorities the security configuration derives from them
   * (the test support does not run its converter; real tokens go through it in
   * AuditoriaKeycloakIT).
   */
  private static JwtRequestPostProcessor withRoles(String... roles) {
    return jwt()
        .jwt(
            token ->
                token
                    .subject(UUID.randomUUID().toString())
                    .claim("realm_access", Map.of("roles", List.of(roles))))
        .authorities(
            Arrays.stream(roles)
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role))
                .toList());
  }
}
