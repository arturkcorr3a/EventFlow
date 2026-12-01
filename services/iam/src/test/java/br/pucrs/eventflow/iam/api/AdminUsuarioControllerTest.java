package br.pucrs.eventflow.iam.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.pucrs.eventflow.iam.application.AdminUsuarioService;
import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.Pagina;
import br.pucrs.eventflow.iam.application.UsuarioNaoEncontradoException;
import br.pucrs.eventflow.iam.config.SecurityConfig;
import br.pucrs.eventflow.iam.domain.ContaUsuario;
import br.pucrs.eventflow.iam.domain.EstadoUsuario;
import br.pucrs.eventflow.iam.domain.Papel;
import br.pucrs.eventflow.iam.domain.PapelNaoGerenciavelException;
import br.pucrs.eventflow.iam.domain.PropriaContaException;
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
 * The user management routes (gestao-usuarios spec), with the real security configuration. The
 * roles are given as authorities here; real tokens are exercised by UsuarioKeycloakIT.
 */
@WebMvcTest(
    controllers = AdminUsuarioController.class,
    properties = {
      "KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
      "KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs"
    })
@Import(SecurityConfig.class)
class AdminUsuarioControllerTest {

  private static final String BASE = "/api/iam/admin/usuarios";
  private static final UUID ADMIN = UUID.fromString("a0000000-0000-4000-8000-000000000001");
  private static final UUID CONTA = UUID.fromString("b0000000-0000-4000-8000-000000000002");

  @Autowired private MockMvc mvc;

  @MockitoBean private AdminUsuarioService service;

  // --- Search --------------------------------------------------------------------------------

  @Test
  void adminSearchesWithPagination() throws Exception {
    ContaUsuario maria =
        new ContaUsuario(
            CONTA,
            "Maria Silveira Prado",
            "maria@example.com",
            EstadoUsuario.BLOQUEADO,
            List.of(Papel.CLIENTE, Papel.OPERADOR));
    when(service.buscar("maria", 1, 2)).thenReturn(new Pagina<>(List.of(maria), 3, 1, 2));

    mvc.perform(
            get(BASE).param("busca", "maria").param("page", "1").param("size", "2").with(admin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.itens.length()").value(1))
        .andExpect(jsonPath("$.itens[0].id").value(CONTA.toString()))
        .andExpect(jsonPath("$.itens[0].nome").value("Maria Silveira Prado"))
        .andExpect(jsonPath("$.itens[0].email").value("maria@example.com"))
        .andExpect(jsonPath("$.itens[0].estado").value("BLOQUEADO"))
        .andExpect(jsonPath("$.itens[0].papeis[0]").value("CLIENTE"))
        .andExpect(jsonPath("$.itens[0].papeis[1]").value("OPERADOR"))
        .andExpect(jsonPath("$.total").value(3))
        .andExpect(jsonPath("$.page").value(1))
        .andExpect(jsonPath("$.size").value(2))
        .andExpect(jsonPath("$.totalPages").value(2));
  }

  @Test
  void searchWithoutParametersUsesTheDefaults() throws Exception {
    when(service.buscar(null, 0, 20)).thenReturn(new Pagina<>(List.of(), 0, 0, 20));

    mvc.perform(get(BASE).with(admin()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.itens").isEmpty());
  }

  @ParameterizedTest
  @ValueSource(strings = {"page=-1", "size=0", "size=101", "page=x"})
  void invalidPageIsBadRequest(String query) throws Exception {
    mvc.perform(get(BASE + "?" + query).with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("REQUISICAO_INVALIDA"));

    verify(service, never()).buscar(any(), anyInt(), anyInt());
  }

  @Test
  void searchLongerThanHundredCharactersIsBadRequest() throws Exception {
    when(service.buscar(any(), anyInt(), anyInt())).thenReturn(new Pagina<>(List.of(), 0, 0, 20));

    mvc.perform(get(BASE).param("busca", "a".repeat(100)).with(admin())).andExpect(status().isOk());
    mvc.perform(get(BASE).param("busca", "a".repeat(101)).with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("REQUISICAO_INVALIDA"));
  }

  @Test
  void unavailableProviderOnSearchIsServiceUnavailable() throws Exception {
    when(service.buscar(null, 0, 20))
        .thenThrow(new IdentityProviderUnavailableException("down", null));

    mvc.perform(get(BASE).with(admin()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.codigo").value("PROVEDOR_INDISPONIVEL"));
  }

  // --- Roles ---------------------------------------------------------------------------------

  @Test
  void adminGivesAndTakesRolesAsTheAuthorOfTheToken() throws Exception {
    mvc.perform(put(BASE + "/" + CONTA + "/papeis/OPERADOR").with(admin()))
        .andExpect(status().isNoContent())
        .andExpect(content().string(""));
    mvc.perform(delete(BASE + "/" + CONTA + "/papeis/ADMIN").with(admin()))
        .andExpect(status().isNoContent());

    verify(service).atribuirPapel(ADMIN, CONTA, Papel.OPERADOR);
    verify(service).removerPapel(ADMIN, CONTA, Papel.ADMIN);
  }

  @Test
  void unknownRoleOrMalformedIdIsBadRequest() throws Exception {
    mvc.perform(put(BASE + "/" + CONTA + "/papeis/GERENTE").with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("REQUISICAO_INVALIDA"));
    mvc.perform(put(BASE + "/not-a-uuid/papeis/OPERADOR").with(admin()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("REQUISICAO_INVALIDA"));
    mvc.perform(post(BASE + "/not-a-uuid/bloquear").with(admin()))
        .andExpect(status().isBadRequest());

    verifyNoInteractions(service);
  }

  @Test
  void unmanagedRoleIsUnprocessable() throws Exception {
    doThrow(new PapelNaoGerenciavelException(Papel.ORGANIZADOR))
        .when(service)
        .atribuirPapel(ADMIN, CONTA, Papel.ORGANIZADOR);

    mvc.perform(put(BASE + "/" + CONTA + "/papeis/ORGANIZADOR").with(admin()))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.codigo").value("PAPEL_NAO_GERENCIAVEL"))
        .andExpect(jsonPath("$.mensagem").isNotEmpty());
  }

  @Test
  void actionOnTheOwnAccountIsConflict() throws Exception {
    doThrow(new PropriaContaException("own")).when(service).removerPapel(ADMIN, ADMIN, Papel.ADMIN);
    doThrow(new PropriaContaException("own")).when(service).bloquear(ADMIN, ADMIN);

    mvc.perform(delete(BASE + "/" + ADMIN + "/papeis/ADMIN").with(admin()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.codigo").value("PROPRIA_CONTA"));
    mvc.perform(post(BASE + "/" + ADMIN + "/bloquear").with(admin()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.codigo").value("PROPRIA_CONTA"));
  }

  @Test
  void unknownAccountIsNotFound() throws Exception {
    doThrow(new UsuarioNaoEncontradoException("none"))
        .when(service)
        .atribuirPapel(ADMIN, CONTA, Papel.OPERADOR);

    mvc.perform(put(BASE + "/" + CONTA + "/papeis/OPERADOR").with(admin()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.codigo").value("USUARIO_NAO_ENCONTRADO"));
  }

  // --- Blocking ------------------------------------------------------------------------------

  @Test
  void adminBlocksAndUnblocks() throws Exception {
    mvc.perform(post(BASE + "/" + CONTA + "/bloquear").with(admin()))
        .andExpect(status().isNoContent());
    mvc.perform(post(BASE + "/" + CONTA + "/desbloquear").with(admin()))
        .andExpect(status().isNoContent());

    verify(service).bloquear(ADMIN, CONTA);
    verify(service).desbloquear(ADMIN, CONTA);
  }

  @Test
  void unavailableProviderOnBlockIsServiceUnavailable() throws Exception {
    doThrow(new IdentityProviderUnavailableException("down", null))
        .when(service)
        .bloquear(ADMIN, CONTA);

    mvc.perform(post(BASE + "/" + CONTA + "/bloquear").with(admin()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.codigo").value("PROVEDOR_INDISPONIVEL"));
  }

  // --- Access --------------------------------------------------------------------------------

  @Test
  void requestWithoutTokenIsUnauthorized() throws Exception {
    mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
    mvc.perform(post(BASE + "/" + CONTA + "/bloquear")).andExpect(status().isUnauthorized());

    verifyNoInteractions(service);
  }

  @Test
  void otherRolesAreForbidden() throws Exception {
    mvc.perform(get(BASE).with(roles(ADMIN, "CLIENTE"))).andExpect(status().isForbidden());
    mvc.perform(post(BASE + "/" + CONTA + "/bloquear").with(roles(ADMIN, "CLIENTE", "OPERADOR")))
        .andExpect(status().isForbidden());
    mvc.perform(put(BASE + "/" + CONTA + "/papeis/OPERADOR").with(roles(ADMIN, "ORGANIZADOR")))
        .andExpect(status().isForbidden());
    mvc.perform(delete(BASE + "/" + CONTA + "/papeis/ADMIN").with(roles(ADMIN, "OPERADOR")))
        .andExpect(status().isForbidden());

    verifyNoInteractions(service);
  }

  private static JwtRequestPostProcessor admin() {
    return roles(ADMIN, "CLIENTE", "ADMIN");
  }

  private static JwtRequestPostProcessor roles(UUID subject, String... roles) {
    return jwt()
        .jwt(token -> token.subject(subject.toString()).claim("email", "admin@example.com"))
        .authorities(
            Arrays.stream(roles)
                .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role))
                .toList());
  }
}
