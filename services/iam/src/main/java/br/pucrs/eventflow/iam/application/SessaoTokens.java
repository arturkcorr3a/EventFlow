package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.TokenSessao;
import java.time.Duration;

/**
 * What the SPA receives when a session starts or is renewed.
 *
 * @param token new value of the session cookie
 * @param accessToken signed JWT for the API calls
 * @param accessTokenValidity how long the access token lasts
 * @param validade how long the session lasts, the lifetime of the cookie
 */
public record SessaoTokens(
    TokenSessao token, String accessToken, Duration accessTokenValidity, Duration validade) {

  @Override
  public String toString() {
    return "SessaoTokens[token=" + token + ", validade=" + validade + "]";
  }
}
