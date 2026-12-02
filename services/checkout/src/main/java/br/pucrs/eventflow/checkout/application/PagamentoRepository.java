package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.Pagamento;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Storage of the payment attempts, the {@code pagamento} table (outbound port, US-30). */
public interface PagamentoRepository {

  /** Stores a new attempt. */
  void insert(Pagamento pagamento);

  /**
   * The attempt with this id, locked until the end of the transaction. Callers lock the order
   * first, so that the order and its attempts are always locked in the same sequence.
   */
  Optional<Pagamento> lockById(UUID pagamentoId);

  /** The attempt whose charge in the gateway has this id. */
  Optional<Pagamento> findByTransacaoId(String transacaoId);

  /** The attempt with this id, without locking it. */
  Optional<Pagamento> findById(UUID pagamentoId);

  /** The attempts of an order, oldest first. */
  List<Pagamento> findByPedidoId(UUID pedidoId);

  /** Up to {@code limite} attempts waiting for their refund, oldest first (design D3). */
  List<Pagamento> findEstornosPendentes(int limite);

  /** Stores the state, charge, refusal reason and instants of an attempt. */
  void update(Pagamento pagamento);

  /**
   * Marks a refund as done, provided the attempt still waits for it.
   *
   * @return whether the attempt changed; false when another instance did it first
   */
  boolean concluirEstorno(Pagamento estornado);
}
