package br.pucrs.eventflow.checkout.application;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks the HMAC-SHA256 signature of the payment webhook (US-30, design D5). The gateway signs the
 * exact bytes of the body with the shared secret and sends {@code sha256=<hex>}; the signature is
 * recomputed over the bytes received and compared in constant time.
 */
public final class WebhookSignature {

  /** Header with the signature. */
  public static final String HEADER = "X-Webhook-Assinatura";

  /** Name of the environment variable with the secret, used in error messages. */
  public static final String SECRET_VARIABLE = "PAGAMENTO_WEBHOOK_SECRET";

  /** Shortest accepted secret, in bytes. */
  public static final int MIN_SECRET_BYTES = 32;

  private static final String ALGORITHM = "HmacSHA256";
  private static final String PREFIX = "sha256=";

  private final SecretKeySpec key;

  /**
   * Creates the checker.
   *
   * @throws IllegalStateException when the secret is missing or shorter than {@value
   *     #MIN_SECRET_BYTES} bytes; the message names the variable, never the value
   */
  public WebhookSignature(String secret) {
    byte[] bytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
    if (bytes.length < MIN_SECRET_BYTES) {
      throw new IllegalStateException(
          SECRET_VARIABLE + " must have at least " + MIN_SECRET_BYTES + " bytes");
    }
    this.key = new SecretKeySpec(bytes, ALGORITHM);
  }

  /** The signature header value for a body, {@code sha256=<hex>}. */
  public String sign(byte[] body) {
    return PREFIX + HexFormat.of().formatHex(mac(body));
  }

  /** Whether {@code header} is the signature of {@code body}; false when absent or malformed. */
  public boolean isValid(byte[] body, String header) {
    if (header == null || !header.startsWith(PREFIX)) {
      return false;
    }
    byte[] received;
    try {
      received = HexFormat.of().parseHex(header.substring(PREFIX.length()).trim());
    } catch (IllegalArgumentException e) {
      return false;
    }
    return MessageDigest.isEqual(mac(body == null ? new byte[0] : body), received);
  }

  private byte[] mac(byte[] body) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(key);
      return mac.doFinal(body);
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException("HmacSHA256 is not available", e);
    }
  }
}
