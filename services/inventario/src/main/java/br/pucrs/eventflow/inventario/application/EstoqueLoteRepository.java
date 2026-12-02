package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Lote;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Remaining quantities of the lots, locked and changed by the reservations (outbound port). */
public interface EstoqueLoteRepository {

  /**
   * Locks every batch of these sectors until the end of the transaction, in ascending order of id
   * (US-23, design D2), and returns them.
   */
  List<Lote> lockBySetores(Collection<UUID> setorIds);

  /**
   * Takes {@code quantidade} places from the batch, only if it has them.
   *
   * @throws IllegalStateException when the batch does not have them; the caller's transaction must
   *     then roll back
   */
  void take(UUID loteId, int quantidade);

  /** Gives {@code quantidade} places back to the batch (US-24, design D2). */
  void giveBack(UUID loteId, int quantidade);
}
