package br.pucrs.eventflow.simulador.messaging;

import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Signs the webhook body with HMAC-SHA256 and the secret shared with the Checkout (US-30, design
 * D5). The signature covers the exact bytes sent, so the receiver recomputes it over what it read.
 */
public final class WebhookSigner {

  /** Header with the signature, {@code sha256=<hex>}. */
  public static final String HEADER = "X-Webhook-Assinatura";

  /** Name of the environment variable with the secret, used in error messages. */
  public static final String SECRET_VARIABLE = "PAGAMENTO_WEBHOOK_SECRET";

  /** Shortest accepted secret, in bytes. */
  public static final int MIN_SECRET_BYTES = 32;

  private static final String ALGORITHM = "HmacSHA256";

  private final SecretKeySpec key;

  /**
   * Creates the signer.
   *
   * @throws IllegalStateException when the secret is missing or shorter than {@value
   *     #MIN_SECRET_BYTES} bytes; the message names the variable, never the value
   */
  public WebhookSigner(String secret) {
    byte[] bytes = secret == null ? new byte[0] : secret.getBytes(StandardCharsets.UTF_8);
    if (bytes.length < MIN_SECRET_BYTES) {
      throw new IllegalStateException(
          SECRET_VARIABLE + " must be set with at least " + MIN_SECRET_BYTES + " bytes");
    }
    this.key = new SecretKeySpec(bytes, ALGORITHM);
  }

  /** The value of the signature header for this body. */
  public String sign(byte[] body) {
    try {
      Mac mac = Mac.getInstance(ALGORITHM);
      mac.init(key);
      return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
    } catch (NoSuchAlgorithmException | InvalidKeyException e) {
      throw new IllegalStateException("HmacSHA256 is not available", e);
    }
  }
}
