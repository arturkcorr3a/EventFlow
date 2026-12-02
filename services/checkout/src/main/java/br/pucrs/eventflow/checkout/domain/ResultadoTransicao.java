package br.pucrs.eventflow.checkout.domain;

/**
 * Outcome of applying a reason to an order: the order after it (unchanged when rejected) and the
 * history entry to record either way.
 */
public record ResultadoTransicao(Pedido pedido, TransicaoPedido transicao) {

  /** Whether the transition was accepted. */
  public boolean aceita() {
    return transicao.aceita();
  }
}
