package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.domain.DadosLote;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Body of the create and update calls of a lot; validation belongs to the domain. */
record LoteRequest(
    UUID setorId,
    String nome,
    BigDecimal preco,
    Integer quantidade,
    Instant inicioVenda,
    Instant fimVenda) {

  DadosLote paraDominio() {
    return new DadosLote(setorId, nome, preco, quantidade, inicioVenda, fimVenda);
  }
}
