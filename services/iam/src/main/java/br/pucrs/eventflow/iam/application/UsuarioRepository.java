package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.EstadoUsuario;
import br.pucrs.eventflow.iam.domain.Usuario;
import java.util.Optional;
import java.util.UUID;

/** Storage of the user profiles (outbound port). */
public interface UsuarioRepository {

  /** The profile linked to the Keycloak account with this id (the {@code sub} of the JWT). */
  Optional<Usuario> findByKeycloakId(UUID keycloakId);

  /**
   * Inserts the profile or, when its {@code keycloakId} already has one, updates that profile's
   * name and e-mail. Returns the stored profile, whose id and creation instant win over the given
   * ones when two first accesses of the same user race.
   */
  Usuario save(Usuario usuario);

  /**
   * Sets the state of the profile linked to the Keycloak account, if there is one; a missing
   * profile is not created. Returns whether a profile was changed.
   */
  boolean updateEstado(UUID keycloakId, EstadoUsuario estado);
}
