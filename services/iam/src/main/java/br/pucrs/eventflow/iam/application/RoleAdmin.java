package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.Papel;
import java.util.UUID;

/**
 * Realm roles of the accounts in the identity provider, changed through its admin API (outbound
 * port).
 *
 * <p>Both operations are idempotent: granting a role the account has, or revoking one it lacks,
 * succeeds. Both throw {@link IdentityProviderUnavailableException} when the provider cannot be
 * reached, refuses the call or is not configured.
 */
public interface RoleAdmin {

  /** Gives the realm role to the account. */
  void grant(UUID keycloakId, Papel papel);

  /** Takes the realm role from the account. */
  void revoke(UUID keycloakId, Papel papel);
}
