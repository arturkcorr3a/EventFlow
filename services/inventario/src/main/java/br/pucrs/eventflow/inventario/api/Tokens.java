package br.pucrs.eventflow.inventario.api;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

/** Reads the user of the request from the access token. */
final class Tokens {

  private Tokens() {}

  /**
   * The {@code sub} of the token as a user id. A token whose subject is not a Keycloak user id (a
   * service account, for instance) does not identify a customer and is answered with 401, as in the
   * IAM (US-12).
   */
  static UUID userId(Jwt token) {
    if (token == null || token.getSubject() == null) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "token has no subject");
    }
    try {
      return UUID.fromString(token.getSubject());
    } catch (IllegalArgumentException e) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "subject is not a user id");
    }
  }
}
