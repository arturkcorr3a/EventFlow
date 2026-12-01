package br.pucrs.eventflow.iam.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.pucrs.eventflow.iam.application.CnpjDuplicadoException;
import br.pucrs.eventflow.iam.application.OrganizadorComResponsavel;
import br.pucrs.eventflow.iam.application.OrganizadorService;
import br.pucrs.eventflow.iam.application.Responsavel;
import br.pucrs.eventflow.iam.application.SolicitacaoExistenteException;
import br.pucrs.eventflow.iam.application.SolicitacaoNaoEncontradaException;
import br.pucrs.eventflow.iam.config.SecurityConfig;
import br.pucrs.eventflow.iam.domain.CnpjInvalidoException;
import br.pucrs.eventflow.iam.domain.Organizador;
import br.pucrs.eventflow.iam.domain.SolicitacaoInvalidaException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Routes of the person's own accreditation request (gestao-organizadores spec). */
@WebMvcTest(
    controllers = OrganizadorController.class,
    properties = {
      "KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
      "KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs"
    })
@Import(SecurityConfig.class)
class OrganizadorControllerTest {

  private static final UUID KEYCLOAK_ID = UUID.randomUUID();
  private static final String BODY =
      """
      {"razaoSocial": "Produtora Sul Ltda", "cnpj": "11.222.333/0001-81",
       "contato": "51 99999-0000"}
      """;

  @Autowired private MockMvc mvc;

  @MockitoBean private OrganizadorService service;

  @Test
  void requestIsCreatedPending() throws Exception {
    OrganizadorComResponsavel created = pendente();
    when(service.solicitar(
            KEYCLOAK_ID,
            "Ana Souza",
            "ana@example.com",
            "Produtora Sul Ltda",
            "11.222.333/0001-81",
            "51 99999-0000"))
        .thenReturn(created);

    mvc.perform(
            post("/api/iam/organizadores")
                .with(cliente())
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/iam/organizadores/me"))
        .andExpect(jsonPath("$.id").value(created.organizador().id().toString()))
        .andExpect(jsonPath("$.razaoSocial").value("Produtora Sul Ltda"))
        .andExpect(jsonPath("$.cnpj").value("11222333000181"))
        .andExpect(jsonPath("$.contato").value("51 99999-0000"))
        .andExpect(jsonPath("$.estado").value("PENDENTE"))
        .andExpect(jsonPath("$.solicitadoEm").value("2026-11-30T12:00:00Z"))
        .andExpect(jsonPath("$.decididoEm").doesNotExist())
        .andExpect(jsonPath("$.responsavel.nome").value("Ana Souza"))
        .andExpect(jsonPath("$.responsavel.email").value("ana@example.com"));
  }

  @Test
  void invalidFieldsAreListed() throws Exception {
    when(service.solicitar(any(), any(), any(), any(), any(), any()))
        .thenThrow(new SolicitacaoInvalidaException(List.of("razaoSocial", "contato")));

    postRequest()
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("SOLICITACAO_INVALIDA"))
        .andExpect(jsonPath("$.campos[0]").value("razaoSocial"))
        .andExpect(jsonPath("$.campos[1]").value("contato"));
  }

  @Test
  void invalidCnpjIsABadRequest() throws Exception {
    when(service.solicitar(any(), any(), any(), any(), any(), any()))
        .thenThrow(new CnpjInvalidoException("check digits"));

    postRequest()
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("CNPJ_INVALIDO"))
        .andExpect(jsonPath("$.mensagem").value("CNPJ inválido. Confira os dígitos."));
  }

  @Test
  void repeatedCnpjIsAConflict() throws Exception {
    when(service.solicitar(any(), any(), any(), any(), any(), any()))
        .thenThrow(new CnpjDuplicadoException("taken"));

    postRequest()
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.codigo").value("CNPJ_DUPLICADO"));
  }

  @Test
  void secondRequestIsAConflict() throws Exception {
    when(service.solicitar(any(), any(), any(), any(), any(), any()))
        .thenThrow(new SolicitacaoExistenteException("exists"));

    postRequest()
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.codigo").value("SOLICITACAO_EXISTENTE"));
  }

  @Test
  void requestWithoutBodyIsMalformed() throws Exception {
    mvc.perform(
            post("/api/iam/organizadores").with(cliente()).contentType(MediaType.APPLICATION_JSON))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("REQUISICAO_INVALIDA"));
  }

  @Test
  void requestWithoutTokenIsUnauthorized() throws Exception {
    mvc.perform(
            post("/api/iam/organizadores").contentType(MediaType.APPLICATION_JSON).content(BODY))
        .andExpect(status().isUnauthorized());

    verify(service, never()).solicitar(any(), any(), any(), any(), any(), any());
  }

  @Test
  void tokenWithoutAUserIdIsUnauthorized() throws Exception {
    mvc.perform(
            post("/api/iam/organizadores")
                .with(
                    jwt()
                        .jwt(
                            token ->
                                token
                                    .subject("service-account-eventflow-iam")
                                    .claim("email", "x@example.com")))
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isUnauthorized());

    verify(service, never()).solicitar(any(), any(), any(), any(), any(), any());
  }

  @Test
  void ownRequestIsReturned() throws Exception {
    OrganizadorComResponsavel mine = pendente();
    when(service.minhaSolicitacao(KEYCLOAK_ID)).thenReturn(mine);

    mvc.perform(get("/api/iam/organizadores/me").with(cliente()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.estado").value("PENDENTE"))
        .andExpect(jsonPath("$.cnpj").value("11222333000181"));
  }

  @Test
  void personWithoutRequestGetsNotFound() throws Exception {
    when(service.minhaSolicitacao(KEYCLOAK_ID))
        .thenThrow(new SolicitacaoNaoEncontradaException("none"));

    mvc.perform(get("/api/iam/organizadores/me").with(cliente()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.codigo").value("SOLICITACAO_NAO_ENCONTRADA"));
  }

  private org.springframework.test.web.servlet.ResultActions postRequest() throws Exception {
    return mvc.perform(
        post("/api/iam/organizadores")
            .with(cliente())
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY));
  }

  private static JwtRequestPostProcessor cliente() {
    return jwt()
        .jwt(
            token ->
                token
                    .subject(KEYCLOAK_ID.toString())
                    .claim("name", "Ana Souza")
                    .claim("email", "ana@example.com"));
  }

  static OrganizadorComResponsavel pendente() {
    return new OrganizadorComResponsavel(
        Organizador.solicitar(
            UUID.randomUUID(),
            "Produtora Sul Ltda",
            "11222333000181",
            "51 99999-0000",
            Instant.parse("2026-11-30T12:00:00Z")),
        new Responsavel(KEYCLOAK_ID, "Ana Souza", "ana@example.com"));
  }
}
