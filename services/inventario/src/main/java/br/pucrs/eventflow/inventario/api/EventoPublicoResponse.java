package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.EventoNoCatalogo;
import java.time.Instant;
import java.util.UUID;

/** A published event in the public catalog list: no owner, no internal state. */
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

  static EventoPublicoResponse de(EventoNoCatalogo e) {
    return new EventoPublicoResponse(
        e.id(),
        e.nome(),
        e.descricao(),
        e.categoria(),
        e.dataHora(),
        e.local(),
        e.cidade(),
        e.imagemUrl(),
        e.aberturaVendasEm());
  }
}
