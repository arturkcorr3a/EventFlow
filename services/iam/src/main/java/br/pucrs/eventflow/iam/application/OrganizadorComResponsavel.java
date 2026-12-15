package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.Organizador;

/** An accreditation request together with the person who made it. */
public record OrganizadorComResponsavel(Organizador organizador, Responsavel responsavel) {}
