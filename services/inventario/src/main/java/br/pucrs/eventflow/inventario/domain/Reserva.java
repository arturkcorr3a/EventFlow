package br.pucrs.eventflow.inventario.domain;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Temporary hold of places of an event by a customer, valid for {@link #DURACAO}. */
public record Reserva(
    UUID id,
    UUID eventoId,
    UUID clienteId,
    EstadoReserva estado,
    Instant criadaEm,
    Instant expiraEm,
    Instant encerradaEm,
    List<ReservaItem> itens) {

  /** How long a reservation holds its places before it expires (enunciado and US-24). */
  public static final Duration DURACAO = Duration.ofMinutes(10);

  /** Requires every field except the closing instant, and at least one item. */
  public Reserva {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(eventoId, "eventoId");
    Objects.requireNonNull(clienteId, "clienteId");
    Objects.requireNonNull(estado, "estado");
    Objects.requireNonNull(criadaEm, "criadaEm");
    Objects.requireNonNull(expiraEm, "expiraEm");
    itens = List.copyOf(itens);
    if (itens.isEmpty()) {
      throw new IllegalArgumentException("a reservation needs at least one item");
    }
  }

  /** A new active reservation created now, expiring {@link #DURACAO} later. */
  public static Reserva create(
      UUID eventoId, UUID clienteId, List<ReservaItem> itens, Instant now) {
    return new Reserva(
        UUID.randomUUID(),
        eventoId,
        clienteId,
        EstadoReserva.ATIVA,
        now,
        now.plus(DURACAO),
        null,
        itens);
  }

  /** Whether the given user owns the reservation. */
  public boolean isOwnedBy(UUID userId) {
    return clienteId.equals(userId);
  }

  /** Sum of the unit prices of the items. */
  public BigDecimal valorTotal() {
    return itens.stream().map(ReservaItem::precoUnitario).reduce(BigDecimal.ZERO, BigDecimal::add);
  }
}
