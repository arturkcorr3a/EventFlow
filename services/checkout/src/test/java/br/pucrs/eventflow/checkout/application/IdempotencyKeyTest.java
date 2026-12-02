package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Validation of the Idempotency-Key header and of the settings (US-28). */
class IdempotencyKeyTest {

  static final UUID CLIENTE = UUID.randomUUID();

  @Test
  void absentOrBlankKeyIsMissing() {
    for (String header : new String[] {null, "", "   "}) {
      assertThatThrownBy(
              () -> IdempotencyKey.of(CLIENTE, IdempotencyOperation.CRIAR_PEDIDO, header))
          .isInstanceOfSatisfying(
              IdempotencyKeyException.class,
              e -> assertThat(e.reason()).isEqualTo(IdempotencyKeyException.Reason.MISSING));
    }
  }

  @Test
  void keyLongerThan255IsInvalid() {
    String longKey = "k".repeat(256);

    assertThatThrownBy(() -> IdempotencyKey.of(CLIENTE, IdempotencyOperation.CRIAR_PEDIDO, longKey))
        .isInstanceOfSatisfying(
            IdempotencyKeyException.class,
            e -> assertThat(e.reason()).isEqualTo(IdempotencyKeyException.Reason.INVALID));
  }

  @Test
  void keyUpTo255IsAcceptedInItsScope() {
    IdempotencyKey key =
        IdempotencyKey.of(CLIENTE, IdempotencyOperation.PAGAR_PEDIDO, "k".repeat(255));

    assertThat(key.clienteId()).isEqualTo(CLIENTE);
    assertThat(key.operacao()).isEqualTo(IdempotencyOperation.PAGAR_PEDIDO);
    assertThat(key.chave()).hasSize(255);
  }

  @Test
  void settingsRequirePositiveDurations() {
    assertThatThrownBy(() -> new IdempotencySettings(Duration.ZERO, Duration.ofSeconds(60)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new IdempotencySettings(Duration.ofHours(24), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThat(new IdempotencySettings(Duration.ofHours(24), Duration.ofSeconds(60)).ttl())
        .isEqualTo(Duration.ofHours(24));
  }

  @Test
  void hashIsTheSha256OfTheCanonicalRequest() {
    assertThat(IdempotencyService.hash("abc"))
        .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
  }
}
