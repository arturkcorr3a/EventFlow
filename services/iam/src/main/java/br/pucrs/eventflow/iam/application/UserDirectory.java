package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.ContaUsuario;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The accounts of the identity provider, searched and enabled or disabled through its admin API
 * (outbound port, US-16).
 *
 * <p>Every operation throws {@link IdentityProviderUnavailableException} when the provider cannot
 * be reached, refuses the call or is not configured.
 */
public interface UserDirectory {

  /**
   * Accounts whose username, first name, last name or e-mail contain every word of {@code busca},
   * ignoring case, in a stable order; {@code busca} null or blank matches every account. Technical
   * accounts of clients are left out.
   */
  List<ContaUsuario> search(String busca, int first, int max);

  /** How many accounts {@link #search} matches for the same text. */
  long count(String busca);

  /** The account with this id, or empty when there is none. */
  Optional<ContaUsuario> find(UUID id);

  /** Enables or disables the account; idempotent. */
  void setEnabled(UUID id, boolean enabled);

  /** Ends every session of the account in the provider; idempotent. */
  void logout(UUID id);
}
