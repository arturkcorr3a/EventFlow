package br.pucrs.eventflow.simulador.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.simulador.application.CobrancaAceita;
import br.pucrs.eventflow.simulador.application.IdempotencyStore;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** States of an idempotency key (design D6). */
class InMemoryIdempotencyStoreTest {

  private final InMemoryIdempotencyStore<CobrancaAceita> store = new InMemoryIdempotencyStore<>();
  private final CobrancaAceita aceita =
      new CobrancaAceita(UUID.randomUUID(), "pag-1", BigDecimal.TEN, "1111", Instant.now());

  @Test
  void newKeyStarts() {
    assertThat(store.claim("k", "h1")).isInstanceOf(IdempotencyStore.Started.class);
  }

  @Test
  void sameKeyAndBodyWhileProcessingIsInProgress() {
    store.claim("k", "h1");

    assertThat(store.claim("k", "h1")).isInstanceOf(IdempotencyStore.InProgress.class);
  }

  @Test
  void differentBodyIsMismatchInProgressOrCompleted() {
    store.claim("k", "h1");
    assertThat(store.claim("k", "h2")).isInstanceOf(IdempotencyStore.Mismatch.class);

    store.complete("k", aceita);
    assertThat(store.claim("k", "h2")).isInstanceOf(IdempotencyStore.Mismatch.class);
  }

  @Test
  void completedKeyReplaysTheStoredAnswer() {
    store.claim("k", "h1");
    store.complete("k", aceita);

    assertThat(store.claim("k", "h1")).isEqualTo(new IdempotencyStore.Replay<>(aceita));
  }

  @Test
  void releasedKeyStartsAgain() {
    store.claim("k", "h1");
    store.release("k");

    assertThat(store.claim("k", "h2")).isInstanceOf(IdempotencyStore.Started.class);
  }

  @Test
  void completingAnUnknownKeyDoesNothing() {
    store.complete("other", aceita);

    assertThat(store.claim("other", "h1")).isInstanceOf(IdempotencyStore.Started.class);
  }
}
