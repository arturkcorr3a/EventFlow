package br.pucrs.eventflow.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UsuarioTest {

  private static final UUID KEYCLOAK_ID = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

  @Test
  void newUserIsActiveAndCreatedNow() {
    Usuario usuario = Usuario.create(KEYCLOAK_ID, "Ana Souza", "ana@example.com", NOW);

    assertThat(usuario.id()).isNotNull();
    assertThat(usuario.keycloakId()).isEqualTo(KEYCLOAK_ID);
    assertThat(usuario.nome()).isEqualTo("Ana Souza");
    assertThat(usuario.email()).isEqualTo("ana@example.com");
    assertThat(usuario.estado()).isEqualTo(EstadoUsuario.ATIVO);
    assertThat(usuario.criadoEm()).isEqualTo(NOW);
  }

  @Test
  void eachNewUserGetsItsOwnId() {
    Usuario first = Usuario.create(KEYCLOAK_ID, "Ana Souza", "ana@example.com", NOW);
    Usuario second = Usuario.create(UUID.randomUUID(), "Bruno Lima", "bruno@example.com", NOW);

    assertThat(first.id()).isNotEqualTo(second.id());
  }

  @Test
  void updateFromProviderChangesOnlyNameAndEmail() {
    Usuario usuario = Usuario.create(KEYCLOAK_ID, "Ana Souza", "ana@example.com", NOW);

    Usuario updated = usuario.updateFromProvider("Ana Souza Lima", "ana.lima@example.com");

    assertThat(updated.nome()).isEqualTo("Ana Souza Lima");
    assertThat(updated.email()).isEqualTo("ana.lima@example.com");
    assertThat(updated.id()).isEqualTo(usuario.id());
    assertThat(updated.keycloakId()).isEqualTo(KEYCLOAK_ID);
    assertThat(updated.estado()).isEqualTo(usuario.estado());
    assertThat(updated.criadoEm()).isEqualTo(NOW);
  }

  @Test
  void updateWithTheSameDataKeepsAnEqualProfile() {
    Usuario usuario = Usuario.create(KEYCLOAK_ID, "Ana Souza", "ana@example.com", NOW);

    assertThat(usuario.updateFromProvider("Ana Souza", "ana@example.com")).isEqualTo(usuario);
  }

  @Test
  void nameAndEmailAreTrimmed() {
    Usuario usuario = Usuario.create(KEYCLOAK_ID, "  Ana Souza ", " ana@example.com ", NOW);

    assertThat(usuario.nome()).isEqualTo("Ana Souza");
    assertThat(usuario.email()).isEqualTo("ana@example.com");
  }

  @Test
  void blankNameIsRejected() {
    assertThatThrownBy(() -> Usuario.create(KEYCLOAK_ID, " ", "ana@example.com", NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("nome");
  }

  @Test
  void missingEmailIsRejected() {
    assertThatThrownBy(() -> Usuario.create(KEYCLOAK_ID, "Ana Souza", null, NOW))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("email");
  }

  @Test
  void missingKeycloakIdIsRejected() {
    assertThatThrownBy(() -> Usuario.create(null, "Ana Souza", "ana@example.com", NOW))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("keycloakId");
  }
}
