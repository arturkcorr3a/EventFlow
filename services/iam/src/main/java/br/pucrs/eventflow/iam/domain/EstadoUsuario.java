package br.pucrs.eventflow.iam.domain;

/**
 * State of a user account in the platform. The Admin blocks and unblocks accounts (US-16); the
 * identity provider is the source of truth, and the profile keeps a copy.
 */
public enum EstadoUsuario {
  ATIVO,
  BLOQUEADO
}
