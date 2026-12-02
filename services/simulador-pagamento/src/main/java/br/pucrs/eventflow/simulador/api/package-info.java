/**
 * Inbound HTTP adapter: controllers, DTOs and error handling.
 *
 * <p>Controllers use the {@code /api/simulador-pagamento} prefix. The API Gateway does not route
 * it: the Checkout calls the simulator directly on the internal network. Depends only on {@code
 * application} and {@code domain}.
 */
package br.pucrs.eventflow.simulador.api;
