package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Storage of the orders, their items and their history (outbound port). */
public interface PedidoRepository {

  /**
   * Stores a new order with its items.
   *
   * @throws PedidoJaExisteException when the reservation already has an order
   */
  void insert(Pedido pedido);

  /** The order with this id, with its items. */
  Optional<Pedido> findById(UUID pedidoId);

  /**
   * The order with this id, with its items, locked until the end of the transaction, so that
   * transitions of the same order run one at a time (design D6).
   */
  Optional<Pedido> lockById(UUID pedidoId);

  /** Whether the reservation already has an order. */
  boolean existsByReservaId(UUID reservaId);

  /** The id of the order of the reservation, if it has one (US-32). */
  Optional<UUID> findIdByReservaId(UUID reservaId);

  /**
   * Stores the new state of an order and increments its version, provided the stored version is
   * still {@code pedido.versao()} (design D6).
   *
   * @throws IllegalStateException when the order changed in the meantime; the caller's transaction
   *     must then roll back
   */
  void updateEstado(Pedido pedido);

  /** Appends an entry, accepted or rejected, to the history of an order. */
  void insertTransicao(TransicaoPedido transicao);

  /** The history of an order, oldest first, accepted and rejected entries alike. */
  List<TransicaoPedido> findHistorico(UUID pedidoId);
}
