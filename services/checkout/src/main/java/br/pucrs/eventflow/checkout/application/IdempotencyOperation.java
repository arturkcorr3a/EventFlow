package br.pucrs.eventflow.checkout.application;

/**
 * The purchase operation an {@code Idempotency-Key} belongs to (US-28, design D2). Each purchase
 * route has one; the same key value in two operations is two independent keys.
 */
public enum IdempotencyOperation {
  /** {@code POST /api/checkout/pedidos}. */
  CRIAR_PEDIDO,
  /** The payment route of US-30. */
  PAGAR_PEDIDO
}
