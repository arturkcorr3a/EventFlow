package br.pucrs.eventflow.inventario.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Storage of the transactional outbox. */
public interface OutboxRepository {

  /** Writes a message in the current transaction. */
  void registrar(NovaMensagem mensagem, Instant agora);

  /**
   * Locks up to {@code limite} pending rows in order of sequence, skipping rows locked by others.
   */
  List<MensagemOutbox> reservarPendentes(int limite);

  /** Marks a row as published. */
  void marcarPublicada(UUID id, Instant em);
}
