package br.pucrs.eventflow.simulador.persistence;

import br.pucrs.eventflow.simulador.application.CobrancaAceita;
import br.pucrs.eventflow.simulador.application.IdempotencyStore;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Repository;

/**
 * Idempotency keys kept in memory. The claim is atomic, so two simultaneous requests with the same
 * key cannot both start processing.
 */
@Repository
public class InMemoryIdempotencyStore implements IdempotencyStore {

  private final ConcurrentMap<String, Entry> entries = new ConcurrentHashMap<>();

  @Override
  public Claim claim(String key, String requestHash) {
    AtomicReference<Claim> claim = new AtomicReference<>();
    entries.compute(
        key,
        (k, existing) -> {
          if (existing == null) {
            claim.set(new Started());
            return new Entry(requestHash, null);
          }
          if (!existing.requestHash().equals(requestHash)) {
            claim.set(new Mismatch());
          } else if (existing.response() == null) {
            claim.set(new InProgress());
          } else {
            claim.set(new Replay(existing.response()));
          }
          return existing;
        });
    return claim.get();
  }

  @Override
  public void complete(String key, CobrancaAceita response) {
    entries.computeIfPresent(key, (k, existing) -> new Entry(existing.requestHash(), response));
  }

  @Override
  public void release(String key) {
    entries.remove(key);
  }

  /** A key and its answer; {@code response} is {@code null} while the request is in progress. */
  private record Entry(String requestHash, CobrancaAceita response) {}
}
