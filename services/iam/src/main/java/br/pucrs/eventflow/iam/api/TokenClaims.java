package br.pucrs.eventflow.iam.api;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

/**
 * The person identified by an access token, read the same way as in {@code GET /api/iam/me}: a
 * token without a user id or e-mail does not identify a person of the platform (401).
 */
record TokenClaims(UUID keycloakId, String nome, String email) {

  static TokenClaims of(Jwt token) {
    UUID keycloakId;
    try {
      keycloakId = UUID.fromString(String.valueOf(token.getSubject()));
    } catch (IllegalArgumentException e) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "subject is not a user id");
    }
    String email = token.getClaimAsString("email");
    if (email == null || email.isBlank()) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "token has no e-mail");
    }
    // Accounts without a full name (created by an admin) fall back to the username.
    String nome = token.getClaimAsString("name");
    if (nome == null || nome.isBlank()) {
      nome = token.getClaimAsString("preferred_username");
    }
    return new TokenClaims(keycloakId, nome, email);
  }
}
