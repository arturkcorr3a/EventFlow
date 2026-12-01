package br.pucrs.eventflow.iam.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Rules of the user management by the Admin (design D3 of US-16), checked before the identity
 * provider is called. The author is the account of the Admin who calls (the {@code sub} of the
 * token); the target is the account being changed.
 */
public final class GestaoConta {

  private GestaoConta() {}

  /**
   * Allows giving or taking only OPERADOR and ADMIN, and never taking ADMIN from the author's own
   * account, so there is always at least one Admin left.
   *
   * @throws PapelNaoGerenciavelException for CLIENTE and ORGANIZADOR
   * @throws PropriaContaException when the author takes ADMIN from their own account
   */
  public static void checkRoleChange(UUID autor, UUID conta, Papel papel, boolean grant) {
    Objects.requireNonNull(papel, "papel");
    if (!papel.isManagedByAdmin()) {
      throw new PapelNaoGerenciavelException(papel);
    }
    if (!grant && papel == Papel.ADMIN && Objects.equals(autor, conta)) {
      throw new PropriaContaException("Account " + conta + " cannot take ADMIN from itself");
    }
  }

  /**
   * Allows blocking any account but the author's own.
   *
   * @throws PropriaContaException when the author blocks their own account
   */
  public static void checkBlock(UUID autor, UUID conta) {
    if (Objects.equals(autor, conta)) {
      throw new PropriaContaException("Account " + conta + " cannot block itself");
    }
  }
}
