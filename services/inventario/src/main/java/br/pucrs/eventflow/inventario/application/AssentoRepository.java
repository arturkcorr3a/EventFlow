package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Assento;
import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.Setor;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Sectors and seats of the event maps as the reservations need them, with the seat locks (outbound
 * port).
 */
public interface AssentoRepository {

  /** The sectors with these ids that exist. */
  List<Setor> findSetores(Collection<UUID> setorIds);

  /** The seats with these ids that exist, with their sector, event and state, without locking. */
  List<Assento> findAssentos(Collection<UUID> assentoIds);

  /**
   * Locks, until the end of the transaction, the free seats with these ids that no other
   * transaction holds, in ascending order of id, and returns them. Seats locked by another
   * transaction are skipped instead of waited for (US-23, design D1), and seats that are not free
   * are neither locked nor returned, so that a reservation never holds a seat the expiration
   * (US-24) needs while it waits for the batches.
   */
  List<Assento> tryLockAssentos(Collection<UUID> assentoIds);

  /**
   * Locks the seats with these ids until the end of the transaction, in ascending order of id,
   * waiting for any transaction that holds them. Used to give seats back (US-24, design D2), which
   * must not skip any of them.
   */
  List<Assento> lockAssentos(Collection<UUID> assentoIds);

  /**
   * Moves the seats from {@code from} to {@code to}, only if all of them are in {@code from}.
   *
   * @throws IllegalStateException when a seat was not in {@code from}; the caller's transaction
   *     must then roll back
   */
  void changeAssentos(Collection<UUID> assentoIds, EstadoAssento from, EstadoAssento to);
}
