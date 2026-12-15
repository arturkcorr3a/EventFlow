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

  /**
   * Active and still within its deadline: the only situation in which it can be paid (US-24, design
   * D3). From {@code expiraEm} on it is closed, even before the worker expires it.
   */
  public boolean isOpen(Instant now) {
    return estado == EstadoReserva.ATIVA && now.isBefore(expiraEm);
  }

  /**
   * The reservation expired at {@code now}.
   *
   * @throws ReservaEncerradaException when it is not active or its deadline has not passed
   */
  public Reserva expire(Instant now) {
    if (estado != EstadoReserva.ATIVA || now.isBefore(expiraEm)) {
      throw new ReservaEncerradaException(id, estado);
    }
    return close(EstadoReserva.EXPIRADA, now);
  }

  /**
   * The reservation confirmed by its payment. EXPIRADA and CANCELADA are final, and an active
   * reservation past its deadline can no longer be paid, so a late payment never reactivates it.
   *
   * @throws ReservaEncerradaException when the reservation is not open
   */
  public Reserva confirm(Instant now) {
    return confirmPaidAt(now);
  }

  /**
   * The reservation confirmed by a payment made at {@code pagoEm} (US-30, design D2): the deadline
   * is judged by the instant of the payment, not by when its confirmation arrives. A reservation
   * still ACTIVE, paid before {@code expiraEm}, is confirmed even if the confirmation comes after
   * the deadline, as long as the expiration worker has not closed it yet.
   *
   * @throws ReservaEncerradaException when the reservation was not open at {@code pagoEm}
   */
  public Reserva confirmPaidAt(Instant pagoEm) {
    if (!isOpen(pagoEm)) {
      throw new ReservaEncerradaException(id, estado);
    }
    return new Reserva(
        id, eventoId, clienteId, EstadoReserva.CONFIRMADA, criadaEm, expiraEm, null, itens);
  }

  /**
   * The reservation given up by its customer before paying (US-25, design D3). Only an open
   * reservation can be cancelled: a paid one (CONFIRMADA), a closed one or one past its deadline
   * cannot.
   *
   * @throws ReservaEncerradaException when the reservation is not open
   */
  public Reserva cancel(Instant now) {
    if (!isOpen(now)) {
      throw new ReservaEncerradaException(id, estado);
    }
    return close(EstadoReserva.CANCELADA, now);
  }

  /** The same reservation in a final state, closed at {@code now}. */
  private Reserva close(EstadoReserva finalState, Instant now) {
    return new Reserva(id, eventoId, clienteId, finalState, criadaEm, expiraEm, now, itens);
  }

  /** Sum of the unit prices of the items. */
  public BigDecimal valorTotal() {
    return itens.stream().map(ReservaItem::precoUnitario).reduce(BigDecimal.ZERO, BigDecimal::add);
  }
}
