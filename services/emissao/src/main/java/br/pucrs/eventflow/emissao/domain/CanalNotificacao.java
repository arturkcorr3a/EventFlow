package br.pucrs.eventflow.emissao.domain;

/**
 * Channel of a notification. Only e-mail has a story in the backlog (US-36); the column already
 * takes other channels (docs/modelo-dados-conceitual.md, section 7).
 */
public enum CanalNotificacao {
  EMAIL
}
