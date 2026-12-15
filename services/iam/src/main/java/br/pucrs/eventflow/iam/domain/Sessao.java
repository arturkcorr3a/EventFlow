package br.pucrs.eventflow.iam.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * Session of a user in the identity provider, kept by the IAM on behalf of the SPA.
 *
 * <p>{@code refreshToken} is the provider's refresh token, which never leaves the IAM. {@code sub}
 * identifies the user. {@code validade} is how long the session still lasts: the time to live of
 * its entry in storage.
 */
public record Sessao(String refreshToken, String sub, Duration validade) {

  /** Requires every field, with a positive validity. */
  public Sessao {
    refreshToken = requireText(refreshToken, "refreshToken");
    sub = requireText(sub, "sub");
    Objects.requireNonNull(validade, "validade");
    if (validade.isNegative() || validade.isZero()) {
      throw new IllegalArgumentException("validade must be positive");
    }
  }

  private static String requireText(String value, String field) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " must not be blank");
    }
    return value;
  }

  @Override
  public String toString() {
    return "Sessao[sub=" + sub + ", validade=" + validade + "]";
  }
}
