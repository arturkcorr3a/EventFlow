package br.pucrs.eventflow.inventario.application;

import java.util.List;
import java.util.UUID;

/**
 * Some of the places asked for are not available: seats that are not free and sectors whose batches
 * on sale do not have the quantity. Nothing was reserved.
 */
public class ReservationConflictException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final List<UUID> assentosEmConflito;
  private final List<UUID> setoresSemDisponibilidade;

  /** Creates the exception with the unavailable seats and sectors. */
  public ReservationConflictException(
      List<UUID> assentosEmConflito, List<UUID> setoresSemDisponibilidade) {
    super("places not available");
    this.assentosEmConflito = List.copyOf(assentosEmConflito);
    this.setoresSemDisponibilidade = List.copyOf(setoresSemDisponibilidade);
  }

  /** Seats asked for that are not free. */
  public List<UUID> assentosEmConflito() {
    return assentosEmConflito;
  }

  /** Sectors whose batches on sale do not have the places asked for. */
  public List<UUID> setoresSemDisponibilidade() {
    return setoresSemDisponibilidade;
  }
}
