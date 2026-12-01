package br.pucrs.eventflow.inventario.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A lot of tickets of one sector: price, quantity and sale period. Immutable. */
public record Lote(
    UUID id,
    UUID setorId,
    String nome,
    int ordem,
    BigDecimal preco,
    int quantidade,
    int quantidadeDisponivel,
    Instant inicioVenda,
    Instant fimVenda) {

  /** A new lot with all its tickets available, from checked fields. */
  public static Lote novo(DadosLote d) {
    return new Lote(
        UUID.randomUUID(),
        d.setorId(),
        d.nome().trim(),
        0,
        d.preco(),
        d.quantidade(),
        d.quantidade(),
        d.inicioVenda(),
        d.fimVenda());
  }

  /** This lot with new fields, keeping id and sector; only valid while there are no sales. */
  public Lote com(DadosLote d) {
    return new Lote(
        id,
        setorId,
        d.nome().trim(),
        ordem,
        d.preco(),
        d.quantidade(),
        d.quantidade(),
        d.inicioVenda(),
        d.fimVenda());
  }

  /** Whether no ticket was reserved or sold yet, so the lot may still be changed or removed. */
  public boolean semVendas() {
    return quantidadeDisponivel == quantidade;
  }

  /** Whether no ticket is left. */
  public boolean esgotado() {
    return quantidadeDisponivel == 0;
  }

  /** Whether the sale period is over. */
  public boolean vencido(Instant agora) {
    return !agora.isBefore(fimVenda);
  }

  /** Whether the sale period has started. */
  public boolean iniciado(Instant agora) {
    return !agora.isBefore(inicioVenda);
  }
}
