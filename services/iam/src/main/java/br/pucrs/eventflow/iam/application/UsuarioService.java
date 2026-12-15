package br.pucrs.eventflow.iam.application;

import br.pucrs.eventflow.iam.domain.Usuario;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Keeps the local profile of each user in step with the identity provider. */
@Service
public class UsuarioService {

  private final UsuarioRepository repository;
  private final Clock clock;

  /** Creates the use case over the profile storage and the clock that stamps new profiles. */
  public UsuarioService(UsuarioRepository repository, Clock clock) {
    this.repository = repository;
    this.clock = clock;
  }

  /**
   * Returns the profile of the user identified by the token, creating it on the first access and
   * refreshing name and e-mail with the values of the token.
   */
  public Usuario syncProfile(UUID keycloakId, String nome, String email) {
    Usuario usuario =
        repository
            .findByKeycloakId(keycloakId)
            .map(existing -> existing.updateFromProvider(nome, email))
            .orElseGet(() -> Usuario.create(keycloakId, nome, email, now()));
    return repository.save(usuario);
  }

  /** Truncated to the precision of PostgreSQL timestamps, so that stored values compare equal. */
  private Instant now() {
    return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
  }
}
