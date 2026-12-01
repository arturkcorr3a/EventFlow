package br.pucrs.eventflow.emissao.application;

import java.time.Instant;

/** Messages already consumed ({@code evento_processado}, docs/modelo-dados-conceitual.md, 9.2). */
public interface EventoProcessadoRepository {

  /**
   * Records the message in the current transaction.
   *
   * @return false when it was already recorded, that is, the message was already processed
   */
  boolean registrar(String consumidor, String eventoId, String origem, Instant em);
}
