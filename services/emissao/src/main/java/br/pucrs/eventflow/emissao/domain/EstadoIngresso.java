package br.pucrs.eventflow.emissao.domain;

/**
 * State of a ticket: issued, or used at the entrance (the entry validation is not in the backlog
 * yet, docs/modelo-dados-conceitual.md, section 12, point 3).
 */
public enum EstadoIngresso {
  EMITIDO,
  UTILIZADO
}
