package br.pucrs.eventflow.emissao.application;

import br.pucrs.eventflow.emissao.domain.Notificacao;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Storage of the receipt notifications ({@code notificacao}, US-36). */
public interface NotificacaoRepository {

  /**
   * Inserts the notification in the current transaction, unless the order already has one in its
   * channel.
   *
   * @return whether it was inserted
   */
  boolean registrar(Notificacao notificacao);

  /**
   * Locks, until the end of the transaction, the pending notification due at {@code agora} that
   * waits the longest, skipping the ones another transaction holds.
   */
  Optional<Notificacao> travarProximaVencida(Instant agora);

  /** Stores the new state, attempts, error and instants of the notification. */
  void atualizar(Notificacao notificacao);

  /** The e-mail notification of the order, if any. */
  Optional<Notificacao> buscarPorPedido(UUID pedidoId);
}
