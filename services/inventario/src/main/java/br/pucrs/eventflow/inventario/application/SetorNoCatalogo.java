package br.pucrs.eventflow.inventario.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A sector on the event page: capacity, free seats (numbered sectors only), the lot on sale and
 * whether there is anything to buy.
 */
public record SetorNoCatalogo(
    UUID id,
    String nome,
    String tipo,
    int capacidade,
    Integer assentosLivres,
    LoteNoCatalogo loteVigente,
    boolean disponivel) {

  /** The lot on sale in a sector. */
  public record LoteNoCatalogo(
      UUID id,
      String nome,
      BigDecimal preco,
      int quantidadeDisponivel,
      Instant inicioVenda,
      Instant fimVenda) {}
}
