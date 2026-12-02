package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;

/** Port for publishing navigation events directly to Kafka without blocking the caller. */
public interface PublicadorNavegacao {

  /** Dispatches a single navigation event asynchronously, logging and dropping on broker error. */
  void publicar(EventoNavegacao evento);
}
