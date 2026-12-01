package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.domain.Evento;
import java.time.Instant;
import java.util.UUID;

/** A published event as the public catalog shows it: no owner, no internal state. */
record EventoPublicoResponse(
    UUID id,
    String nome,
    String descricao,
    String categoria,
    Instant dataHora,
    String local,
    String cidade,
    String imagemUrl,
    Instant aberturaVendasEm) {

  static EventoPublicoResponse de(Evento e) {
    return new EventoPublicoResponse(
        e.id(),
        e.dados().nome(),
        e.dados().descricao(),
        e.dados().categoria(),
        e.dados().dataHora(),
        e.dados().local(),
        e.dados().cidade(),
        e.imagemUrl(),
        e.dados().aberturaVendasEm());
  }
}
