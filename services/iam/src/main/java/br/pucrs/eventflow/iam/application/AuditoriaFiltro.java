package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.TipoAuditoria;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Criteria of a search in the audit trail; every one is optional and they combine.
 *
 * @param usuario e-mail or id (of the profile or of the Keycloak account), or null
 * @param tipo kind of record, or null
 * @param de start of the period, inclusive, or null
 * @param ate end of the period, exclusive, or null
 */
public record AuditoriaFiltro(String usuario, TipoAuditoria tipo, Instant de, Instant ate) {

  /** Blank user becomes null; a period that ends before it starts is refused. */
  public AuditoriaFiltro {
    usuario = usuario == null || usuario.isBlank() ? null : usuario.strip();
    if (de != null && ate != null && de.isAfter(ate)) {
      throw new IllegalArgumentException("de must not be after ate");
    }
  }

  /** The user criterion as an id, when it has the form of one. */
  public Optional<UUID> usuarioId() {
    if (usuario == null) {
      return Optional.empty();
    }
    try {
      return Optional.of(UUID.fromString(usuario));
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /** The user criterion as an e-mail, when it is not an id. */
  public Optional<String> usuarioEmail() {
    return usuario == null || usuarioId().isPresent() ? Optional.empty() : Optional.of(usuario);
  }
}
