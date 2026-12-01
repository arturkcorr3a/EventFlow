package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoPublicado;

/** Port for persisting ingested navigation events and event/sector projections. */
public interface TelemetriaIngestaoRepository {

  /** Stores a consumed raw navigation event in {@code evento_navegacao}. */
  void salvarNavegacao(EventoNavegacao evento);

  /** Upserts event and sector projections from {@code event.published}. */
  void salvarEventoReferencia(EventoPublicado evento);
}
