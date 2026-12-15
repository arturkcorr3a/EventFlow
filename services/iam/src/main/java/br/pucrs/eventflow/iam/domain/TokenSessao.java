package br.pucrs.eventflow.iam.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Opaque value that identifies a session to the browser (the session cookie).
 *
 * <p>Only its {@link #hash()} is stored, so whoever reads the storage cannot present the value
 * back. The value never shows in {@link #toString()}, to keep it out of logs.
 */
public record TokenSessao(String value) {

  private static final int SIZE_IN_BYTES = 32;
  private static final SecureRandom RANDOM = new SecureRandom();

  /** Requires a non-blank value. */
  public TokenSessao {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("value must not be blank");
    }
  }

  /** A new random value: 256 bits, URL-safe Base64 without padding (cookie friendly). */
  public static TokenSessao generate() {
    byte[] bytes = new byte[SIZE_IN_BYTES];
    RANDOM.nextBytes(bytes);
    return new TokenSessao(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
  }

  /** SHA-256 of the value, in lowercase hexadecimal: what identifies the session in storage. */
  public String hash() {
    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is required by every Java platform", e);
    }
  }

  @Override
  public String toString() {
    return "TokenSessao[hash=" + hash() + "]";
  }
}
