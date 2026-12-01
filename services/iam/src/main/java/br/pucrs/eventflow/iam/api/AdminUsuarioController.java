package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.AdminUsuarioService;
import br.pucrs.eventflow.iam.domain.Papel;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * The Admin's management of the accounts (US-16). The role ADMIN is required by the security
 * configuration for every route under {@code /api/iam/admin}; the account of the Admin who calls is
 * the {@code sub} of the token.
 */
@RestController
@RequestMapping("/api/iam/admin/usuarios")
class AdminUsuarioController {

  static final int MAX_PAGE_SIZE = 100;
  static final int MAX_BUSCA = 100;

  private final AdminUsuarioService service;

  AdminUsuarioController(AdminUsuarioService service) {
    this.service = service;
  }

  /** Accounts whose name or e-mail contain every word of {@code busca}; all when it is blank. */
  @GetMapping
  PaginaResponse<ContaUsuarioResponse> buscar(
      @RequestParam(required = false) String busca,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new BadRequestException("page must be >= 0 and size between 1 and " + MAX_PAGE_SIZE);
    }
    if (busca != null && busca.length() > MAX_BUSCA) {
      throw new BadRequestException("busca must have at most " + MAX_BUSCA + " characters");
    }
    return PaginaResponse.de(service.buscar(busca, page, size), ContaUsuarioResponse::de);
  }

  /** Gives OPERADOR or ADMIN to the account. */
  @PutMapping("/{id}/papeis/{papel}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void atribuirPapel(
      @AuthenticationPrincipal Jwt token, @PathVariable UUID id, @PathVariable Papel papel) {
    service.atribuirPapel(autor(token), id, papel);
  }

  /** Takes OPERADOR or ADMIN from the account. */
  @DeleteMapping("/{id}/papeis/{papel}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void removerPapel(
      @AuthenticationPrincipal Jwt token, @PathVariable UUID id, @PathVariable Papel papel) {
    service.removerPapel(autor(token), id, papel);
  }

  /** Blocks the account: no login and no session renewal from now on. */
  @PostMapping("/{id}/bloquear")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void bloquear(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
    service.bloquear(autor(token), id);
  }

  /** Unblocks the account: the person logs in again. */
  @PostMapping("/{id}/desbloquear")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void desbloquear(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
    service.desbloquear(autor(token), id);
  }

  /** The account of the Admin who calls. */
  private static UUID autor(Jwt token) {
    try {
      return UUID.fromString(String.valueOf(token.getSubject()));
    } catch (IllegalArgumentException e) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "subject is not a user id");
    }
  }
}
