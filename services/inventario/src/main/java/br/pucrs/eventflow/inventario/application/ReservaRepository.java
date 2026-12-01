package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Reserva;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Storage of the reservations and their items (outbound port). */
public interface ReservaRepository {

  /** Stores a new reservation with its items. */
  void insert(Reserva reserva);

  /** The reservation with this id, with its items. */
  Optional<Reserva> findById(UUID reservaId);

  /**
   * Locks until the end of the transaction up to {@code limit} active reservations whose deadline
   * is at or before {@code now}, oldest deadline first, skipping the ones another transaction holds
   * (US-24, design D1), and returns their ids.
   */
  List<UUID> lockExpired(Instant now, int limit);

  /**
   * Stores the final state and closing instant of a reservation that was active.
   *
   * @throws IllegalStateException when the stored reservation is no longer active; the caller's
   *     transaction must then roll back
   */
  void close(Reserva reserva);
}
