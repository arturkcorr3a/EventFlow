package br.pucrs.eventflow.simulador.domain;

import java.util.UUID;

/** Thrown when a refund is requested for a charge that is not approved (US-30). */
public class CobrancaNaoEstornavelException extends RuntimeException {

  /** Creates the exception for the charge and the state it is in. */
  public CobrancaNaoEstornavelException(UUID transacaoId, EstadoCobranca estado) {
    super("Charge " + transacaoId + " is " + estado + " and cannot be refunded");
  }
}
