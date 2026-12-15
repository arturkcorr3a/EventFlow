package br.pucrs.eventflow.telemetria.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Domain projection of {@code reservation.created}, {@code expired} and {@code cancelled}. */
public record EventoReserva(
    UUID reservaId,
    UUID eventoId,
    UUID clienteId,
    EstadoReserva estado,
    Instant criadaEm,
    Instant expiraEm,
    Instant encerradaEm,
    List<ItemReserva> itens) {

  /** Validates reservation lifecycle event fields. */
  public EventoReserva {
    if (reservaId == null) {
      throw new TelemetriaInvalidaException("reservaId is required");
    }
    if (eventoId == null) {
      throw new TelemetriaInvalidaException("eventoId is required");
    }
    if (clienteId == null) {
      throw new TelemetriaInvalidaException("clienteId is required");
    }
    if (estado == null) {
      throw new TelemetriaInvalidaException("estado is required");
    }
    if (criadaEm == null) {
      throw new TelemetriaInvalidaException("criadaEm is required");
    }
    if (expiraEm == null) {
      throw new TelemetriaInvalidaException("expiraEm is required");
    }
    if (itens == null || itens.isEmpty()) {
      throw new TelemetriaInvalidaException("itens must not be empty");
    }
    for (ItemReserva item : itens) {
      if (item == null) {
        throw new TelemetriaInvalidaException("itens must not contain null items");
      }
    }
    itens = List.copyOf(itens);
  }
}
