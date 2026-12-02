package br.pucrs.eventflow.checkout.application;

import java.util.UUID;

/** The order does not exist, or it belongs to another user (who must not learn that it exists). */
public class PedidoNaoEncontradoException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Creates the exception for the missing order. */
  public PedidoNaoEncontradoException(UUID pedidoId) {
    super("order " + pedidoId + " not found");
  }
}
