package br.pucrs.eventflow.simulador.domain;

import java.util.UUID;

/** Thrown when the webhook of a charge is requested before it was first sent. */
public class CobrancaPendenteException extends RuntimeException {

  /** Creates the exception for the pending charge. */
  public CobrancaPendenteException(UUID transacaoId) {
    super("Charge " + transacaoId + " has not been concluded yet");
  }
}
