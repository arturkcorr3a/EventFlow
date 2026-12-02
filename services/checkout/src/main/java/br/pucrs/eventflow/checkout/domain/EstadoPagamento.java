package br.pucrs.eventflow.checkout.domain;

/**
 * State of one payment attempt of an order (US-30; PAGAMENTO in docs/modelo-dados-conceitual.md,
 * section 6). PENDENTE waits for the gateway; APROVADO, RECUSADO, FALHA and ESTORNADO are final for
 * the attempt; ESTORNO_PENDENTE is an approval the order could not take, waiting for its refund.
 */
public enum EstadoPagamento {
  /** Sent, or about to be sent, to the gateway; the result comes by webhook. */
  PENDENTE,
  /** Approved by the gateway and applied to the order (PAGO). */
  APROVADO,
  /** Declined by the gateway. */
  RECUSADO,
  /** The gateway answered an error or could not be reached: nothing was charged. */
  FALHA,
  /** Approved by the gateway too late, or for an attempt given up: the money must go back. */
  ESTORNO_PENDENTE,
  /** The gateway confirmed the refund. */
  ESTORNADO
}
