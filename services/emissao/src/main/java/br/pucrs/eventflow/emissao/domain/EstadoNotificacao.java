package br.pucrs.eventflow.emissao.domain;

/**
 * State of a receipt notification (US-36): waiting for its first or next attempt, sent, or given up
 * after the maximum number of attempts.
 */
public enum EstadoNotificacao {
  PENDENTE,
  ENVIADA,
  FALHA
}
