package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.domain.Evento;
import java.time.Instant;
import java.util.UUID;

/** An event as the organizer sees it. */
record EventoResponse(
    UUID id,
    String nome,
    String descricao,
    String categoria,
    Instant dataHora,
    String local,
    String cidade,
    String imagemUrl,
    Instant aberturaVendasEm,
    String estado,
    Instant criadoEm) {

  static EventoResponse de(Evento e) {
    return new EventoResponse(
        e.id(),
        e.dados().nome(),
        e.dados().descricao(),
        e.dados().categoria(),
        e.dados().dataHora(),
        e.dados().local(),
        e.dados().cidade(),
        e.imagemUrl(),
        e.dados().aberturaVendasEm(),
        e.estado().name(),
        e.criadoEm());
  }
}
