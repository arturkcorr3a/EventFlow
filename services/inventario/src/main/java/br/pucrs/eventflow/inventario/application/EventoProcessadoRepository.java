package br.pucrs.eventflow.inventario.application;

import java.time.Instant;

/** Messages already consumed, in {@code evento_processado} (outbound port, US-32). */
public interface EventoProcessadoRepository {

  /**
   * Records a consumed message inside the current transaction, so that it is stored together with
   * its effect.
   *
   * @return {@code true} if the message had not been processed yet; {@code false} if it is a repeat
   */
  boolean registrarSeNovo(String consumidor, String eventoId, String origem, Instant processadoEm);
}
