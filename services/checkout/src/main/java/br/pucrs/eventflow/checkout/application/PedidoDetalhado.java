package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.util.List;

/** An order with its history, oldest entry first, accepted and rejected entries alike. */
public record PedidoDetalhado(Pedido pedido, List<TransicaoPedido> historico) {

  /** Copies the history. */
  public PedidoDetalhado {
    historico = List.copyOf(historico);
  }

  /** Only the accepted transitions, which are what the customer sees. */
  public List<TransicaoPedido> transicoesAceitas() {
    return historico.stream().filter(TransicaoPedido::aceita).toList();
  }
}
