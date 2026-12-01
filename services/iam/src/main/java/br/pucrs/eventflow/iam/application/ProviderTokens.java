package br.pucrs.eventflow.iam.application;

import java.time.Duration;

/**
 * Tokens answered by the identity provider for a session.
 *
 * @param accessToken signed JWT handed to the SPA
 * @param accessTokenValidity how long the access token lasts
 * @param refreshToken kept by the IAM, never handed to the SPA
 * @param sessionValidity how long the refresh token (and so the session) still lasts
 * @param sub the user the tokens were issued to
 */
public record ProviderTokens(
    String accessToken,
    Duration accessTokenValidity,
    String refreshToken,
    Duration sessionValidity,
    String sub) {

  @Override
  public String toString() {
    return "ProviderTokens[sub=" + sub + ", sessionValidity=" + sessionValidity + "]";
  }
}
