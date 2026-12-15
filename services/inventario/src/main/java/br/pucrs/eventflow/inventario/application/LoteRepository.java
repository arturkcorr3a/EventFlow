package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Lote;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Storage of lots. */
public interface LoteRepository {

  /** A sector of an event, as the lots need it. */
  record SetorDoLote(UUID id, String nome, int capacidade) {}

  /** A lot with the name of its sector. */
  record LoteComSetor(Lote lote, String setorNome) {}

  /**
   * Locks the sector until the end of the transaction, so that lots of the same sector are
   * validated one at a time; empty if the sector does not belong to the event.
   */
  Optional<SetorDoLote> bloquearSetor(UUID eventoId, UUID setorId);

  /** The lots of one sector. */
  List<Lote> lotesDoSetor(UUID setorId);

  /** A lot of the event, with its sector name; empty if it belongs to another event. */
  Optional<LoteComSetor> buscar(UUID eventoId, UUID loteId);

  /** Every lot of the event, by sector order and start of sale. */
  List<LoteComSetor> listarDoEvento(UUID eventoId);

  /** Stores a new lot. */
  void inserir(Lote lote);

  /** Overwrites the fields of a lot. */
  void atualizar(Lote lote);

  /** Deletes a lot. */
  void remover(UUID loteId);

  /** Recomputes {@code ordem} of the lots of the sector from their start of sale. */
  void reordenar(UUID setorId);

  /** Sum of the quantities of the lots of each sector of the event (sectors with lots only). */
  Map<UUID, Integer> somaPorSetor(UUID eventoId);
}
