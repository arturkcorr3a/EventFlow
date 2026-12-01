package br.pucrs.eventflow.iam.domain;

/**
 * State of a producer's accreditation as organizer (design D1 of US-15). Only {@code APROVADO}
 * comes with the {@code ORGANIZADOR} role in the identity provider.
 */
public enum EstadoOrganizador {
  PENDENTE,
  APROVADO,
  SUSPENSO
}
