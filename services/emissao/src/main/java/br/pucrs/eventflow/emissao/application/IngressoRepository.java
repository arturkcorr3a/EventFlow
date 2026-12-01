package br.pucrs.eventflow.emissao.application;

import br.pucrs.eventflow.emissao.domain.Ingresso;
import java.util.UUID;

/** Storage of the issued tickets ({@code ingresso}, US-34). */
public interface IngressoRepository {

  /**
   * Inserts the ticket in the current transaction.
   *
   * @throws AssentoJaEmitidoException when its seat already has a ticket
   */
  void inserir(Ingresso ingresso);

  /** Whether the order already has tickets. */
  boolean existeParaPedido(UUID pedidoId);
}
