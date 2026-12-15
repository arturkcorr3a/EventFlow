package br.pucrs.eventflow.inventario.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One place of a reservation, priced by the batch that served it. {@code assentoId} is null in a
 * standing sector.
 */
public record ReservaItem(
    UUID id, UUID setorId, UUID loteId, UUID assentoId, BigDecimal precoUnitario) {

  /** Requires every field except the seat. */
  public ReservaItem {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(setorId, "setorId");
    Objects.requireNonNull(loteId, "loteId");
    Objects.requireNonNull(precoUnitario, "precoUnitario");
  }

  /** A new item for a place served by the given batch. */
  public static ReservaItem of(Lote lote, UUID assentoId) {
    return new ReservaItem(UUID.randomUUID(), lote.setorId(), lote.id(), assentoId, lote.preco());
  }
}
