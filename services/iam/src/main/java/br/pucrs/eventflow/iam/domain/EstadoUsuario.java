package br.pucrs.eventflow.iam.domain;

/** State of a user account in the platform. Blocking (US-16) is not implemented yet. */
public enum EstadoUsuario {
  ATIVO,
  BLOQUEADO
}
