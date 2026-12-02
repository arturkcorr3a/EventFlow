package br.pucrs.eventflow.simulador.domain;

/** Reason sent in the webhook of a declined charge. */
public enum MotivoRecusa {
  CARTAO_RECUSADO,
  SALDO_INSUFICIENTE
}
