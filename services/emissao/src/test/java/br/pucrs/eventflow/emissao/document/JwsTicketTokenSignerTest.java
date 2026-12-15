package br.pucrs.eventflow.emissao.document;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.emissao.domain.ClaimsIngresso;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Requirements "Token assinado do QR Code", "Token não pode ser forjado nem alterado" and the key
 * size of "Chave de assinatura obrigatória" of the ingresso-pdf spec (US-35).
 */
class JwsTicketTokenSignerTest {

  static final String KEY = "test-only-ticket-key-32-bytes-ok";
  static final ClaimsIngresso CLAIMS =
      new ClaimsIngresso(
          UUID.fromString("3f2b8c1e-5a6d-4e7f-9b0a-1c2d3e4f5a6b"),
          "7K3M-Q9TB-2XHR",
          UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d"),
          Instant.parse("2026-12-01T15:30:05Z"));

  private final JwsTicketTokenSigner signer = new JwsTicketTokenSigner(KEY);

  @Test
  void verificationGivesBackTheDataOfTheTicket() {
    String token = signer.sign(CLAIMS);

    assertThat(signer.verify(token)).contains(CLAIMS);
  }

  @Test
  void headerIsHs256WithTheKeyId() {
    String header = decode(signer.sign(CLAIMS).split("\\.")[0]);

    assertThat(header).contains("\"alg\":\"HS256\"").contains("\"kid\":\"ingresso-v1\"");
  }

  @Test
  void sameTicketGivesTheSameToken() {
    assertThat(signer.sign(CLAIMS)).isEqualTo(new JwsTicketTokenSigner(KEY).sign(CLAIMS));
  }

  @Test
  void changedContentIsRejected() {
    String[] parts = signer.sign(CLAIMS).split("\\.");
    String content = decode(parts[1]).replace("7K3M-Q9TB-2XHR", "7K3M-Q9TB-2XHS");

    String forged = parts[0] + "." + encode(content) + "." + parts[2];

    assertThat(signer.verify(forged)).isEmpty();
  }

  @Test
  void changedSignatureIsRejected() {
    String[] parts = signer.sign(CLAIMS).split("\\.");
    // The first character of the signature carries 6 bits of its first byte (the last one may
    // carry only padding bits).
    char first = parts[2].charAt(0);
    String signature = (first == 'A' ? 'B' : 'A') + parts[2].substring(1);
    String forged = parts[0] + "." + parts[1] + "." + signature;

    assertThat(signer.verify(forged)).isEmpty();
  }

  @Test
  void tokenSignedWithAnotherKeyIsRejected() {
    String other = new JwsTicketTokenSigner("another-test-key-also-32-bytes-x").sign(CLAIMS);

    assertThat(signer.verify(other)).isEmpty();
  }

  @Test
  void algorithmNoneIsRejected() {
    String content = decode(signer.sign(CLAIMS).split("\\.")[1]);

    String unsigned = encode("{\"alg\":\"none\"}") + "." + encode(content) + ".";

    assertThat(signer.verify(unsigned)).isEmpty();
  }

  @Test
  void anotherKeyIdIsRejected() {
    String[] parts = signer.sign(CLAIMS).split("\\.");
    String header = encode("{\"kid\":\"ingresso-v2\",\"alg\":\"HS256\"}");

    assertThat(signer.verify(header + "." + parts[1] + "." + parts[2])).isEmpty();
  }

  @Test
  void malformedTextIsRejected() {
    assertThat(signer.verify(null)).isEmpty();
    assertThat(signer.verify("")).isEmpty();
    assertThat(signer.verify("not a token")).isEmpty();
    assertThat(signer.verify("a.b.c")).isEmpty();
  }

  @Test
  void keyShorterThan32BytesIsRefusedWithoutShowingIt() {
    String shortKey = "k".repeat(31);

    assertThatThrownBy(() -> new JwsTicketTokenSigner(shortKey))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("INGRESSO_TOKEN_SECRET")
        .hasMessageContaining("32 bytes")
        .hasMessageNotContaining(shortKey);
    assertThatThrownBy(() -> new JwsTicketTokenSigner(null))
        .hasMessageContaining("INGRESSO_TOKEN_SECRET");
  }

  @Test
  void keySizeCountsUtf8Bytes() {
    // 16 characters, 32 bytes in UTF-8.
    JwsTicketTokenSigner accented = new JwsTicketTokenSigner("é".repeat(16));

    assertThat(accented.verify(accented.sign(CLAIMS))).contains(CLAIMS);
  }

  private static String decode(String part) {
    return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
  }

  private static String encode(String json) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }
}
