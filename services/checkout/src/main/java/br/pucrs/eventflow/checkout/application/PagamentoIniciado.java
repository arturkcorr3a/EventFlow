package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.EstadoPedido;
import br.pucrs.eventflow.checkout.domain.Pagamento;

/**
 * The answer to a started payment (US-30): the attempt as the synchronous answer of the gateway
 * left it, and the state of the order then. It is what the {@code Idempotency-Key} keeps.
 */
public record PagamentoIniciado(Pagamento pagamento, EstadoPedido pedidoEstado) {}
