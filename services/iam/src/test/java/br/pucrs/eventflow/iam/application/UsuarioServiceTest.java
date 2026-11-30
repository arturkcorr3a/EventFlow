package br.pucrs.eventflow.iam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.iam.domain.EstadoUsuario;
import br.pucrs.eventflow.iam.domain.Usuario;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class UsuarioServiceTest {

  private static final UUID KEYCLOAK_ID = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-30T12:00:00.123456789Z");

  private final UsuarioRepository repository = mock(UsuarioRepository.class);
  private final UsuarioService service =
      new UsuarioService(repository, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void firstAccessCreatesAnActiveProfile() {
    when(repository.findByKeycloakId(KEYCLOAK_ID)).thenReturn(Optional.empty());
    when(repository.save(any())).thenAnswer(call -> call.getArgument(0));

    Usuario usuario = service.syncProfile(KEYCLOAK_ID, "Ana Souza", "ana@example.com");

    ArgumentCaptor<Usuario> saved = ArgumentCaptor.forClass(Usuario.class);
    verify(repository).save(saved.capture());
    assertThat(saved.getValue().keycloakId()).isEqualTo(KEYCLOAK_ID);
    assertThat(saved.getValue().nome()).isEqualTo("Ana Souza");
    assertThat(saved.getValue().email()).isEqualTo("ana@example.com");
    assertThat(saved.getValue().estado()).isEqualTo(EstadoUsuario.ATIVO);
    // PostgreSQL keeps microseconds; a value with nanoseconds would not compare equal to itself.
    assertThat(saved.getValue().criadoEm()).isEqualTo("2026-11-30T12:00:00.123456Z");
    assertThat(usuario).isEqualTo(saved.getValue());
  }

  @Test
  void laterAccessUpdatesNameAndEmailOfTheExistingProfile() {
    Usuario existing =
        Usuario.create(
            KEYCLOAK_ID, "Ana Souza", "ana@example.com", Instant.parse("2026-01-01T00:00:00Z"));
    when(repository.findByKeycloakId(KEYCLOAK_ID)).thenReturn(Optional.of(existing));
    when(repository.save(any())).thenAnswer(call -> call.getArgument(0));

    Usuario usuario = service.syncProfile(KEYCLOAK_ID, "Ana Souza Lima", "ana.lima@example.com");

    assertThat(usuario.id()).isEqualTo(existing.id());
    assertThat(usuario.criadoEm()).isEqualTo(existing.criadoEm());
    assertThat(usuario.nome()).isEqualTo("Ana Souza Lima");
    assertThat(usuario.email()).isEqualTo("ana.lima@example.com");
  }

  @Test
  void returnsWhatTheRepositoryStored() {
    Usuario stored =
        Usuario.create(
            KEYCLOAK_ID, "Ana Souza", "ana@example.com", Instant.parse("2026-01-01T00:00:00Z"));
    when(repository.findByKeycloakId(KEYCLOAK_ID)).thenReturn(Optional.empty());
    when(repository.save(any())).thenReturn(stored);

    assertThat(service.syncProfile(KEYCLOAK_ID, "Ana Souza", "ana@example.com")).isSameAs(stored);
  }
}
