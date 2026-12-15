package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.UsuarioService;
import br.pucrs.eventflow.iam.domain.Papel;
import br.pucrs.eventflow.iam.domain.Usuario;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Profile of the authenticated user, synchronized from the claims of the access token. */
@RestController
@RequestMapping("/api/iam")
class PerfilController {

  private final UsuarioService usuarioService;

  PerfilController(UsuarioService usuarioService) {
    this.usuarioService = usuarioService;
  }

  @GetMapping("/me")
  PerfilResponse me(@AuthenticationPrincipal Jwt token) {
    Usuario usuario = usuarioService.syncProfile(keycloakId(token), name(token), email(token));
    List<String> papeis = Papel.fromTokenRoles(realmRoles(token)).stream().map(Enum::name).toList();
    return new PerfilResponse(
        usuario.id(),
        usuario.nome(),
        usuario.email(),
        usuario.estado().name(),
        papeis,
        usuario.criadoEm());
  }

  /** Response of {@code GET /api/iam/me}. */
  record PerfilResponse(
      UUID id, String nome, String email, String estado, List<String> papeis, Instant criadoEm) {}

  /** A token whose subject is not a Keycloak user id does not identify a person of the platform. */
  private static UUID keycloakId(Jwt token) {
    if (token.getSubject() == null) {
      throw unauthorized("token has no subject");
    }
    try {
      return UUID.fromString(token.getSubject());
    } catch (IllegalArgumentException e) {
      throw unauthorized("subject is not a user id");
    }
  }

  /** Full name; accounts without one (created by an admin) fall back to the username. */
  private static String name(Jwt token) {
    String name = token.getClaimAsString("name");
    return name != null && !name.isBlank() ? name : token.getClaimAsString("preferred_username");
  }

  private static String email(Jwt token) {
    String email = token.getClaimAsString("email");
    if (email == null || email.isBlank()) {
      throw unauthorized("token has no e-mail");
    }
    return email;
  }

  private static List<String> realmRoles(Jwt token) {
    Map<String, Object> realmAccess = token.getClaimAsMap("realm_access");
    if (realmAccess == null || !(realmAccess.get("roles") instanceof List<?> roles)) {
      return List.of();
    }
    return roles.stream().map(String::valueOf).toList();
  }

  private static ResponseStatusException unauthorized(String reason) {
    return new ResponseStatusException(HttpStatus.UNAUTHORIZED, reason);
  }
}
