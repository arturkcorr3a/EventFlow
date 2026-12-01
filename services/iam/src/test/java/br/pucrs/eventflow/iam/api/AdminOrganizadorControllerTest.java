package br.pucrs.eventflow.iam.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.OrganizadorComResponsavel;
import br.pucrs.eventflow.iam.application.OrganizadorService;
import br.pucrs.eventflow.iam.application.Pagina;
import br.pucrs.eventflow.iam.application.SolicitacaoNaoEncontradaException;
import br.pucrs.eventflow.iam.config.SecurityConfig;
import br.pucrs.eventflow.iam.domain.EstadoOrganizador;
import br.pucrs.eventflow.iam.domain.TransicaoInvalidaException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The Admin's routes (gestao-organizadores spec), with the real security configuration. The roles
 * are given as authorities here; their conversion from {@code realm_access.roles} is exercised with
 * real tokens by OrganizadorKeycloakIT.
 */
@WebMvcTest(
    controllers = AdminOrganizadorController.class,
    properties = {
      "KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
      "KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs"
    })
@Import(SecurityConfig.class)
class AdminOrganizadorControllerTest {

  private static final String BASE = "/api/iam/admin/organizadores";

  @Autowired private MockMvc mvc;

  @MockitoBean private OrganizadorService service;

  @Test
  void adminListsThePendingRequestsWithTheirPerson() throws Exception {
    OrganizadorComResponsavel item = OrganizadorControllerTest.pendente();
    when(service.listar(EstadoOrganizador.PENDENTE, 1, 2))
        .thenReturn(new Pagina<>(List.of(item), 3, 1, 2));

    mvc.perform(
            get(BASE)
                .param("estado", "PENDENTE")
                .param("page", "1")
                .param("size", "2")
                .with(admin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.itens.length()").value(1))
        .andExpect(jsonPath("$.itens[0].id").value(item.organizador().id().toString()))
        .andExpect(jsonPath("$.itens[0].responsavel.nome").value("Ana Souza"))
        .andExpect(jsonPath("$.itens[0].responsavel.email").value("ana@example.com"))
        .andExpect(jsonPath("$.total").value(3))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.size").value(2))
        .andExpect(jsonPath("$.totalPages").value(2));
  }

  @Test
  void listingWithoutFilterUsesTheDefaults() throws Exception {
    when(service.listar(null, 0, 20)).thenReturn(new Pagina<>(List.of(), 0, 0, 20));

    mvc.perform(get(BASE).with(admin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.itens").isEmpty())
        .andExpect(jsonPath("$.totalPages").value(0));
  }

  @ParameterizedTest
  @ValueSource(strings = {"estado=ATIVO", "page=-1", "size=0", "size=101", "page=x"})
  void invalidListingParametersAreABadRequest(String query) throws Exception {
    mvc.perform(get(BASE + "?" + query).with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("REQUISICAO_INVALIDA"));

    verify(service, never()).listar(any(), anyInt(), anyInt());
  }

  @Test
  void adminApproves() throws Exception {
    OrganizadorComResponsavel pendente = OrganizadorControllerTest.pendente();
    UUID id = pendente.organizador().id();
    OrganizadorComResponsavel aprovado =
        new OrganizadorComResponsavel(
            pendente.organizador().aprovar(Instant.parse("2026-12-01T09:00:00Z")),
            pendente.responsavel());
    when(service.aprovar(id)).thenReturn(aprovado);

    mvc.perform(post(BASE + "/" + id + "/aprovar").with(admin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.estado").value("APROVADO"))
        .andExpect(jsonPath("$.decididoEm").value("2026-12-01T09:00:00Z"));
  }

  @Test
  void adminSuspends() throws Exception {
    OrganizadorComResponsavel pendente = OrganizadorControllerTest.pendente();
    UUID id = pendente.organizador().id();
    when(service.suspender(id))
        .thenReturn(
            new OrganizadorComResponsavel(
                pendente.organizador().suspender(Instant.parse("2026-12-01T09:00:00Z")),
                pendente.responsavel()));

    mvc.perform(post(BASE + "/" + id + "/suspender").with(admin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.estado").value("SUSPENSO"));
  }

  @Test
  void unknownRequestIsNotFound() throws Exception {
    UUID id = UUID.randomUUID();
    when(service.aprovar(id)).thenThrow(new SolicitacaoNaoEncontradaException("none"));

    mvc.perform(post(BASE + "/" + id + "/aprovar").with(admin()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.codigo").value("SOLICITACAO_NAO_ENCONTRADA"));
  }

  @Test
  void repeatedDecisionIsAConflict() throws Exception {
    UUID id = UUID.randomUUID();
    when(service.suspender(id)).thenThrow(new TransicaoInvalidaException("already"));

    mvc.perform(post(BASE + "/" + id + "/suspender").with(admin()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.codigo").value("TRANSICAO_INVALIDA"));
  }

  @Test
  void unavailableIdentityProviderIsAServiceUnavailable() throws Exception {
    UUID id = UUID.randomUUID();
    when(service.aprovar(id)).thenThrow(new IdentityProviderUnavailableException("down", null));

    mvc.perform(post(BASE + "/" + id + "/aprovar").with(admin()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.codigo").value("PROVEDOR_INDISPONIVEL"));
  }

  @Test
  void malformedIdIsABadRequest() throws Exception {
    mvc.perform(post(BASE + "/not-a-uuid/aprovar").with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("REQUISICAO_INVALIDA"));
  }

  @Test
  void organizerAndClientCannotApprove() throws Exception {
    mvc.perform(
            post(BASE + "/" + UUID.randomUUID() + "/aprovar").with(roles("CLIENTE", "ORGANIZADOR")))
        .andExpect(status().isForbidden());
    mvc.perform(post(BASE + "/" + UUID.randomUUID() + "/suspender").with(roles("OPERADOR")))
        .andExpect(status().isForbidden());

    verifyNoInteractions(service);
  }

  @Test
  void nonAdminCannotList() throws Exception {
    mvc.perform(get(BASE).with(roles("CLIENTE"))).andExpect(status().isForbidden());

    verifyNoInteractions(service);
  }

  @Test
  void requestWithoutTokenIsUnauthorized() throws Exception {
    mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
    mvc.perform(post(BASE + "/" + UUID.randomUUID() + "/aprovar"))
        .andExpect(status().isUnauthorized());

    verifyNoInteractions(service);
  }

  private static JwtRequestPostProcessor admin() {
    return roles("CLIENTE", "ADMIN");
  }

  private static JwtRequestPostProcessor roles(String... roles) {
    return jwt()
        .jwt(token -> token.subject(UUID.randomUUID().toString()).claim("email", "x@example.com"))
        .authorities(
            Arrays.stream(roles)
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role))
                .toList());
  }
}
