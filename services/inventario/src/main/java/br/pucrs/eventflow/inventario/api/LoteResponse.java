package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.LoteService.LoteListado;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A lot as the organizer sees it. */
record LoteResponse(
    UUID id,
    UUID setorId,
    String setorNome,
    String nome,
    int ordem,
    BigDecimal preco,
    int quantidade,
    int quantidadeDisponivel,
    Instant inicioVenda,
    Instant fimVenda,
    String situacao) {

  static LoteResponse de(LoteListado l) {
    return new LoteResponse(
        l.lote().id(),
        l.lote().setorId(),
        l.setorNome(),
        l.lote().nome(),
        l.lote().ordem(),
        l.lote().preco(),
        l.lote().quantidade(),
        l.lote().quantidadeDisponivel(),
        l.lote().inicioVenda(),
        l.lote().fimVenda(),
        l.situacao().name());
  }
}
