/**
 * Inbound HTTP and WebSocket adapter: controllers, DTOs and error handling.
 *
 * <p>Controllers use the {@code /api/checkout} prefix, which the API Gateway forwards without
 * rewriting; the payment webhook (US-30) uses {@code /internal/webhooks}, which the gateway does
 * not route. Depends only on {@code application}.
 */
package br.pucrs.eventflow.checkout.api;
