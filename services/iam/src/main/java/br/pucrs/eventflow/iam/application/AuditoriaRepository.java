package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.AuditoriaCredencial;
import java.time.Instant;
import java.util.Optional;

/** Append-only storage of the audit trail and of the read position of each feed. */
public interface AuditoriaRepository {

  /**
   * Adds the record, unless one already exists for the same event of the provider. Returns whether
   * it was added.
   */
  boolean append(AuditoriaCredencial registro);

  /** Instant of the latest event imported from the feed, if any. */
  Optional<Instant> cursor(EventFeed feed);

  /** Moves the read position of the feed forward to the instant; never moves it back. */
  void advanceCursor(EventFeed feed, Instant ultimoEventoEm);

  /** Records matching the criteria, latest first. */
  Pagina<RegistroAuditoria> search(AuditoriaFiltro filtro, int page, int size);
}
