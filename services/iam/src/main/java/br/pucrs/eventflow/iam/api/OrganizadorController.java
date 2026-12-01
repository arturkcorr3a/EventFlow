package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.OrganizadorService;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Accreditation request of the authenticated person, who wants to act as organizer (US-15). */
@RestController
@RequestMapping("/api/iam/organizadores")
class OrganizadorController {

  static final String OWN_REQUEST_PATH = "/api/iam/organizadores/me";

  private final OrganizadorService service;

  OrganizadorController(OrganizadorService service) {
    this.service = service;
  }

  /** Stores a pending request with the company's name, CNPJ and contact. */
  @PostMapping
  ResponseEntity<OrganizadorResponse> solicitar(
      @AuthenticationPrincipal Jwt token, @RequestBody SolicitacaoRequest body) {
    TokenClaims claims = TokenClaims.of(token);
    OrganizadorResponse criado =
        OrganizadorResponse.de(
            service.solicitar(
                claims.keycloakId(),
                claims.nome(),
                claims.email(),
                body.razaoSocial(),
                body.cnpj(),
                body.contato()));
    return ResponseEntity.created(URI.create(OWN_REQUEST_PATH)).body(criado);
  }

  /** The request of the authenticated person, with its current state. */
  @GetMapping("/me")
  OrganizadorResponse minhaSolicitacao(@AuthenticationPrincipal Jwt token) {
    return OrganizadorResponse.de(service.minhaSolicitacao(TokenClaims.of(token).keycloakId()));
  }

  /** Body of {@code POST /api/iam/organizadores}. */
  record SolicitacaoRequest(String razaoSocial, String cnpj, String contato) {}
}
