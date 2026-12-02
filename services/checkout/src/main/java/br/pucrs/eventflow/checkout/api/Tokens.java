package br.pucrs.eventflow.checkout.api;

import br.pucrs.eventflow.checkout.domain.DadosCliente;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

/** Reads the customer of the request from the access token. */
final class Tokens {

  private Tokens() {}

  /**
   * The {@code sub} of the token as a user id. A token whose subject is not a Keycloak user id (a
   * service account, for instance) does not identify a customer and is answered with 401, as in the
   * IAM (US-12) and the Inventário.
   */
  static UUID userId(Jwt token) {
    if (token == null || token.getSubject() == null) {
      throw unauthorized("token has no subject");
    }
    try {
      return UUID.fromString(token.getSubject());
    } catch (IllegalArgumentException e) {
      throw unauthorized("subject is not a user id");
    }
  }

  /**
   * The customer copied into a new order (US-27, design D4): the full name, or the username for
   * accounts without one, and the e-mail, which the receipt of US-36 needs. Without an e-mail the
   * token is refused with 401, as in the profile of the IAM.
   */
  static DadosCliente cliente(Jwt token) {
    UUID id = userId(token);
    String name = token.getClaimAsString("name");
    String nome =
        name != null && !name.isBlank() ? name : token.getClaimAsString("preferred_username");
    String email = token.getClaimAsString("email");
    if (nome == null || nome.isBlank() || email == null || email.isBlank()) {
      throw unauthorized("token has no name or e-mail");
    }
    return new DadosCliente(id, nome, email);
  }

  private static ResponseStatusException unauthorized(String reason) {
    return new ResponseStatusException(HttpStatus.UNAUTHORIZED, reason);
  }
}
