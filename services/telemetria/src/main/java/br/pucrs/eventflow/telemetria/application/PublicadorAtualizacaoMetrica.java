package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.AtualizacaoMetrica;

/** Port for broadcasting committed metric window updates to real-time subscribers (WebSocket). */
public interface PublicadorAtualizacaoMetrica {

  /** Broadcasts a newly committed metric update for an event. */
  void publicar(AtualizacaoMetrica atualizacao);
}
