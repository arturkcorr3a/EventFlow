package br.pucrs.eventflow.simulador.application;

import java.util.UUID;

/** Thrown when no charge has the given identifier (or the simulator was restarted). */
public class CobrancaNaoEncontradaException extends RuntimeException {

  /** Creates the exception for the unknown identifier. */
  public CobrancaNaoEncontradaException(UUID transacaoId) {
    super("Charge not found: " + transacaoId);
  }
}
