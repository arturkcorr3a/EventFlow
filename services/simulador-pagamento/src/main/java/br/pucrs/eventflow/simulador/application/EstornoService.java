package br.pucrs.eventflow.simulador.application;

import br.pucrs.eventflow.simulador.domain.Cobranca;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Refunds approved charges (US-30, design D3), under an {@code Idempotency-Key} with the same
 * semantics as the charge creation: a repetition gets the original answer, the same key for another
 * charge is a reuse and an error is not kept under the key.
 */
public class EstornoService {

  private static final Logger LOG = LoggerFactory.getLogger(EstornoService.class);

  private final CobrancaRepository cobrancas;
  private final IdempotencyStore<EstornoConcluido> idempotency;
  private final Clock clock;

  /** Creates the service over the charges, its own idempotency keys and the clock. */
  public EstornoService(
      CobrancaRepository cobrancas, IdempotencyStore<EstornoConcluido> idempotency, Clock clock) {
    this.cobrancas = cobrancas;
    this.idempotency = idempotency;
    this.clock = clock;
  }

  /**
   * Answer to a refund.
   *
   * @param estorno the refund, as answered the first time
   * @param replayed whether this is the stored answer of a repeated request
   */
  public record Resultado(EstornoConcluido estorno, boolean replayed) {}

  /**
   * Refunds an approved charge once per key.
   *
   * @throws IdempotencyKeyException when the key is missing, invalid, reused or in progress
   * @throws CobrancaNaoEncontradaException when the charge does not exist
   * @throws br.pucrs.eventflow.simulador.domain.CobrancaNaoEstornavelException when it is not
   *     approved
   */
  public Resultado estornar(String idempotencyKey, UUID transacaoId) {
    CobrancaService.validateKey(idempotencyKey);
    switch (idempotency.claim(idempotencyKey, transacaoId.toString())) {
      case IdempotencyStore.Replay<EstornoConcluido> replay -> {
        LOG.info("Refund of charge {} replayed for a repeated request", transacaoId);
        return new Resultado(replay.response(), true);
      }
      case IdempotencyStore.InProgress<EstornoConcluido> p ->
          throw new IdempotencyKeyException(IdempotencyKeyException.Reason.IN_PROGRESS);
      case IdempotencyStore.Mismatch<EstornoConcluido> m ->
          throw new IdempotencyKeyException(IdempotencyKeyException.Reason.REUSED);
      case IdempotencyStore.Started<EstornoConcluido> s -> {
        // Processed below
      }
    }
    boolean completed = false;
    try {
      Cobranca cobranca =
          cobrancas
              .findById(transacaoId)
              .orElseThrow(() -> new CobrancaNaoEncontradaException(transacaoId));
      Instant estornadaEm = cobranca.estornar(clock.instant());
      EstornoConcluido estorno = new EstornoConcluido(transacaoId, cobranca.estado(), estornadaEm);
      idempotency.complete(idempotencyKey, estorno);
      completed = true;
      LOG.info("Charge {} refunded: reference={}", transacaoId, cobranca.referencia());
      return new Resultado(estorno, false);
    } finally {
      if (!completed) {
        idempotency.release(idempotencyKey);
      }
    }
  }
}
