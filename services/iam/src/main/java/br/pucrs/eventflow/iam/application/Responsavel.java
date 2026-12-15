package br.pucrs.eventflow.iam.application;

import java.util.UUID;

/**
 * The person who asked for an accreditation: name and e-mail for the Admin, and the account in the
 * identity provider, whose roles change with the decision.
 */
public record Responsavel(UUID keycloakId, String nome, String email) {}
