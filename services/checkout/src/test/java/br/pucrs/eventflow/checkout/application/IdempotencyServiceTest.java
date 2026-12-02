package br.pucrs.eventflow.checkout.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;

/** The decision table of the claim (US-28, design D4, D5, D7 to D9), without a database. */
class IdempotencyServiceTest {

  static final Instant NOW = Instant.parse("2026-12-02T12:00:00Z");
  static final Duration TTL = Duration.ofHours(24);
  static final Duration TIMEOUT = Duration.ofSeconds(60);
  static final String HASH = "hash-1";
  static final IdempotencyKey KEY =
      new IdempotencyKey(UUID.randomUUID(), IdempotencyOperation.CRIAR_PEDIDO, "k-1");
  static final StoredResponse RESPONSE = new StoredResponse(201, "{\"id\":\"p-1\"}");

  final IdempotencyKeyRepository keys = mock(IdempotencyKeyRepository.class);
  final IdempotencyService service =
      new IdempotencyService(
          keys,
          TransactionOperations.withoutTransaction(),
          Clock.fixed(NOW, ZoneOffset.UTC),
          new IdempotencySettings(TTL, TIMEOUT));

  @Test
  void newKeyStartsInProcessingWithTheExpiration() {
    when(keys.insertIfAbsent(KEY, HASH, NOW, NOW.plus(TTL))).thenReturn(true);

    IdempotencyService.Claim claim = service.claim(KEY, HASH);

    assertThat(claim).isEqualTo(new IdempotencyService.Started(new IdempotencyClaim(KEY, NOW)));
  }

  @Test
  void completedKeyWithTheSameRequestIsReplayed() {
    stored(new IdempotencyKeyRepository.StoredKey(HASH, RESPONSE, NOW.minusSeconds(5), later()));

    assertThat(service.claim(KEY, HASH)).isEqualTo(new IdempotencyService.Replay(RESPONSE));
  }

  @Test
  void keyWithAnotherRequestIsReused() {
    stored(new IdempotencyKeyRepository.StoredKey("other", RESPONSE, NOW.minusSeconds(5), later()));

    assertReason(IdempotencyKeyException.Reason.REUSED);
  }

  @Test
  void keyInProcessingWithAnotherRequestIsReused() {
    stored(new IdempotencyKeyRepository.StoredKey("other", null, NOW.minusSeconds(5), later()));

    assertReason(IdempotencyKeyException.Reason.REUSED);
  }

  @Test
  void keyInProcessingWithTheSameRequestIsInProgress() {
    stored(new IdempotencyKeyRepository.StoredKey(HASH, null, NOW.minusSeconds(59), later()));

    assertReason(IdempotencyKeyException.Reason.IN_PROGRESS);
    verify(keys, never()).restart(any(), any(), any(), any(), any());
  }

  @Test
  void keyStuckPastTheProcessingTimeoutIsTakenOver() {
    Instant stuckSince = NOW.minus(TIMEOUT).minusSeconds(1);
    stored(new IdempotencyKeyRepository.StoredKey(HASH, null, stuckSince, later()));
    when(keys.restart(KEY, stuckSince, HASH, NOW, NOW.plus(TTL))).thenReturn(true);

    assertThat(service.claim(KEY, HASH))
        .isEqualTo(new IdempotencyService.Started(new IdempotencyClaim(KEY, NOW)));
  }

  @Test
  void expiredKeyStartsOverWhateverTheRequest() {
    Instant criadaEm = NOW.minus(TTL).minusSeconds(1);
    stored(new IdempotencyKeyRepository.StoredKey("other", RESPONSE, criadaEm, criadaEm.plus(TTL)));
    when(keys.restart(KEY, criadaEm, HASH, NOW, NOW.plus(TTL))).thenReturn(true);

    assertThat(service.claim(KEY, HASH))
        .isEqualTo(new IdempotencyService.Started(new IdempotencyClaim(KEY, NOW)));
  }

  @Test
  void keyThatKeepsChangingIsInProgress() {
    when(keys.insertIfAbsent(any(), any(), any(), any())).thenReturn(false);
    when(keys.find(KEY)).thenReturn(Optional.empty());

    assertReason(IdempotencyKeyException.Reason.IN_PROGRESS);
    verify(keys, org.mockito.Mockito.times(IdempotencyService.MAX_ATTEMPTS)).find(KEY);
  }

  @Test
  void keyTakenOverByAnotherRequestFirstIsReadAgain() {
    Instant stuckSince = NOW.minus(TIMEOUT).minusSeconds(1);
    when(keys.insertIfAbsent(any(), any(), any(), any())).thenReturn(false);
    when(keys.find(KEY))
        .thenReturn(
            Optional.of(new IdempotencyKeyRepository.StoredKey(HASH, null, stuckSince, later())))
        .thenReturn(Optional.of(new IdempotencyKeyRepository.StoredKey(HASH, null, NOW, later())));
    when(keys.restart(any(), any(), any(), any(), any())).thenReturn(false);

    assertReason(IdempotencyKeyException.Reason.IN_PROGRESS);
  }

  @Test
  void completionWritesTheResponseUnderTheClaimMark() {
    when(keys.complete(KEY, NOW, RESPONSE)).thenReturn(true);

    service.complete(new IdempotencyClaim(KEY, NOW), RESPONSE);

    verify(keys).complete(KEY, NOW, RESPONSE);
  }

  @Test
  void lostCompletionFailsSoThatTheEffectRollsBack() {
    when(keys.complete(KEY, NOW, RESPONSE)).thenReturn(false);

    assertThatThrownBy(() -> service.complete(new IdempotencyClaim(KEY, NOW), RESPONSE))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void releaseDeletesTheClaimAndSwallowsFailures() {
    service.release(new IdempotencyClaim(KEY, NOW));
    verify(keys).release(KEY, NOW);

    when(keys.release(eq(KEY), any())).thenThrow(new IllegalStateException("database down"));
    service.release(new IdempotencyClaim(KEY, NOW));
  }

  @Test
  void purgeDeletesWhatExpiredByNow() {
    when(keys.deleteExpired(NOW)).thenReturn(3);

    assertThat(service.purgeExpired()).isEqualTo(3);
  }

  private void stored(IdempotencyKeyRepository.StoredKey stored) {
    when(keys.insertIfAbsent(any(), any(), any(), any())).thenReturn(false);
    when(keys.find(KEY)).thenReturn(Optional.of(stored));
  }

  private void assertReason(IdempotencyKeyException.Reason reason) {
    assertThatThrownBy(() -> service.claim(KEY, HASH))
        .isInstanceOfSatisfying(
            IdempotencyKeyException.class, e -> assertThat(e.reason()).isEqualTo(reason));
  }

  private static Instant later() {
    return NOW.plus(Duration.ofHours(23));
  }
}
