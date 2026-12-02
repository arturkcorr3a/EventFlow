package br.pucrs.eventflow.simulador.domain;

/** State of a charge: pending until the webhook is first sent, then approved or declined. */
public enum EstadoCobranca {
  PENDENTE,
  APROVADO,
  RECUSADO
}
