package br.pucrs.eventflow.telemetria.application;

import java.time.Instant;

/** Port for idempotent consumer tracking backed by {@code evento_processado}. */
public interface EventoProcessadoRepository {

  /**
   * Records a processed event inside the current ACID transaction.
   *
   * @return {@code true} if the event had not been processed yet; {@code false} if duplicate
   */
  boolean registrarSeNovo(String consumidor, String eventoId, String origem, Instant processadoEm);
}
