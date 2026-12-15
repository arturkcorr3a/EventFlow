package br.pucrs.eventflow.simulador.domain;

/**
 * State of a charge: pending until the webhook is first sent, then approved or declined; an
 * approved charge may be refunded (US-30).
 */
public enum EstadoCobranca {
  PENDENTE,
  APROVADO,
  RECUSADO,
  ESTORNADO
}
