package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.TipoAuditoria;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * A record of the audit trail as the search returns it.
 *
 * @param id id of the record
 * @param tipo kind of credential event
 * @param ocorridoEm when it happened
 * @param ip address the request came from, or null
 * @param usuarioId local profile of the account, when there is one
 * @param keycloakId Keycloak account the event refers to, or null
 * @param email e-mail of the account (from the profile or the events), or the one typed in a failed
 *     login; null when unknown
 * @param detalhes further facts of the event
 */
public record RegistroAuditoria(
    UUID id,
    TipoAuditoria tipo,
    Instant ocorridoEm,
    String ip,
    UUID usuarioId,
    UUID keycloakId,
    String email,
    Map<String, Object> detalhes) {}
