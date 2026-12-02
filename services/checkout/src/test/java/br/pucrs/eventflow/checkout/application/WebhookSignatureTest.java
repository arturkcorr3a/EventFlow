package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** HMAC-SHA256 signature of the payment webhook (US-30, design D5). */
class WebhookSignatureTest {

  static final String SECRET = "segredo-de-teste-com-mais-de-32-bytes";
  static final byte[] BODY = "{\"webhookId\":\"w-1\"}".getBytes(StandardCharsets.UTF_8);

  final WebhookSignature signature = new WebhookSignature(SECRET);

  @Test
  void signatureOfTheSameBodyIsValid() {
    String header = signature.sign(BODY);

    assertThat(header).startsWith("sha256=").hasSize("sha256=".length() + 64);
    assertThat(signature.isValid(BODY, header)).isTrue();
  }

  @Test
  void otherBodyOrOtherSecretIsInvalid() {
    String header = signature.sign(BODY);
    String outroSegredo = new WebhookSignature("outro-segredo-de-teste-com-32-bytes!").sign(BODY);

    assertThat(
            signature.isValid("{\"webhookId\":\"w-2\"}".getBytes(StandardCharsets.UTF_8), header))
        .isFalse();
    assertThat(signature.isValid(BODY, outroSegredo)).isFalse();
  }

  @Test
  void missingOrMalformedHeaderIsInvalid() {
    assertThat(signature.isValid(BODY, null)).isFalse();
    assertThat(signature.isValid(BODY, "")).isFalse();
    assertThat(signature.isValid(BODY, "md5=abc")).isFalse();
    assertThat(signature.isValid(BODY, "sha256=zz")).isFalse();
  }

  @Test
  void shortSecretIsRefusedNamingTheVariable() {
    assertThatThrownBy(() -> new WebhookSignature("curto"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("PAGAMENTO_WEBHOOK_SECRET")
        .hasMessageNotContaining("curto");
    assertThatThrownBy(() -> new WebhookSignature(null)).isInstanceOf(IllegalStateException.class);
  }
}
