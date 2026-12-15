package br.pucrs.eventflow.checkout.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One place bought in an order, with the sector name and price copied from the Inventário. {@code
 * assentoId} and {@code assentoRotulo} are null in a standing sector; the label is also null while
 * the Inventário does not expose it (US-27, design "Conflitos" 3).
 */
public record ItemPedido(
    UUID id,
    UUID setorId,
    String setorNome,
    UUID assentoId,
    String assentoRotulo,
    BigDecimal precoUnitario) {

  /** Requires every field except the seat and its label, and a price that is not negative. */
  public ItemPedido {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(setorId, "setorId");
    Textos.requireText(setorNome, "setorNome");
    Objects.requireNonNull(precoUnitario, "precoUnitario");
    if (precoUnitario.signum() < 0) {
      throw new IllegalArgumentException("precoUnitario must not be negative");
    }
  }

  /** A new item for a place of the reservation. */
  public static ItemPedido of(
      UUID setorId,
      String setorNome,
      UUID assentoId,
      String assentoRotulo,
      BigDecimal precoUnitario) {
    return new ItemPedido(
        UUID.randomUUID(), setorId, setorNome, assentoId, assentoRotulo, precoUnitario);
  }
}
