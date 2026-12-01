package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.domain.TokenSessao;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Cookie that carries the session token: out of reach of scripts ({@code HttpOnly}), never sent
 * from another site ({@code SameSite=Strict}) and only sent to the session routes (design D5 of
 * US-13).
 */
@Component
class SessaoCookie {

  static final String NAME = "eventflow_sessao";
  static final String PATH = "/api/iam/sessao";

  private final boolean secure;

  SessaoCookie(@Value("${eventflow.sessao.cookie-secure}") boolean secure) {
    this.secure = secure;
  }

  /** Cookie with the token, kept by the browser while the session lasts. */
  ResponseCookie create(TokenSessao token, Duration validade) {
    return base(token.value()).maxAge(validade).build();
  }

  /** Cookie that makes the browser drop the session token. */
  ResponseCookie clear() {
    return base("").maxAge(Duration.ZERO).build();
  }

  private ResponseCookie.ResponseCookieBuilder base(String value) {
    return ResponseCookie.from(NAME, value)
        .httpOnly(true)
        .secure(secure)
        .sameSite("Strict")
        .path(PATH);
  }
}
