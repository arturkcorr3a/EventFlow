package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.Sessao;
import br.pucrs.eventflow.iam.domain.TokenSessao;
import java.util.Optional;

/**
 * Storage of the sessions, keyed by the hash of their token and kept for their validity (outbound
 * port).
 */
public interface SessaoRepository {

  /** Stores the session, expiring after its {@code validade}. */
  void save(TokenSessao token, Sessao sessao);

  /**
   * Stores the session only if the token has none, expiring after its {@code validade}. Returns
   * whether it was stored.
   */
  boolean saveIfAbsent(TokenSessao token, Sessao sessao);

  /**
   * Removes the session of the token and returns it, with the validity it still had. Atomic: of two
   * concurrent calls with the same token, only one gets the session.
   */
  Optional<Sessao> take(TokenSessao token);
}
