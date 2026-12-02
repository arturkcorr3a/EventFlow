/**
 * Use cases of the simulator (charges, configuration, webhook delivery) and their outbound ports.
 *
 * <p>Depends only on {@code domain}; the ports are implemented by {@code persistence} (in-memory
 * state) and {@code messaging} (webhook over HTTP).
 */
package br.pucrs.eventflow.simulador.application;
