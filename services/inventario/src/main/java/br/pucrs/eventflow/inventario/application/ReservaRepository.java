package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Reserva;
import java.util.Optional;
import java.util.UUID;

/** Storage of the reservations and their items (outbound port). */
public interface ReservaRepository {

  /** Stores a new reservation with its items. */
  void insert(Reserva reserva);

  /** The reservation with this id, with its items. */
  Optional<Reserva> findById(UUID reservaId);
}
