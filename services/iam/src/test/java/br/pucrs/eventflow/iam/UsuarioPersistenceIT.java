package br.pucrs.eventflow.iam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.iam.application.UsuarioRepository;
import br.pucrs.eventflow.iam.domain.EstadoUsuario;
import br.pucrs.eventflow.iam.domain.Usuario;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** The {@code usuario} table (V2) and its repository, against a real PostgreSQL. */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class UsuarioPersistenceIT {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  private static ConfigurableApplicationContext service;
  private static UsuarioRepository repository;
  private static JdbcClient jdbc;

  @BeforeAll
  static void startService() {
    service =
        new SpringApplicationBuilder(IamApplication.class)
            .run(
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
                "--KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs",
                // Sessions are not used here; Redis and Keycloak are only reached when one starts.
                "--KEYCLOAK_URL=http://localhost:8180",
                "--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa",
                "--REDIS_HOST=localhost",
                "--REDIS_PORT=6379",
                "--REDIS_PASSWORD=unused");
    repository = service.getBean(UsuarioRepository.class);
    jdbc = service.getBean(JdbcClient.class);
  }

  @AfterAll
  static void stopService() {
    service.close();
  }

  @BeforeEach
  void emptyTable() {
    jdbc.sql("DELETE FROM usuario").update();
  }

  @Test
  void migrationCreatesTheTableAfterTheBaseOne() {
    assertThat(
            jdbc.sql("SELECT version FROM flyway_schema_history ORDER BY installed_rank")
                .query(String.class)
                .list())
        .startsWith("1", "2");
  }

  @Test
  void keycloakIdIsUnique() {
    UUID keycloakId = UUID.randomUUID();
    insert(UUID.randomUUID(), keycloakId, "ana@example.com");

    assertThatThrownBy(() -> insert(UUID.randomUUID(), keycloakId, "outra@example.com"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void emailIsUnique() {
    insert(UUID.randomUUID(), UUID.randomUUID(), "ana@example.com");

    assertThatThrownBy(() -> insert(UUID.randomUUID(), UUID.randomUUID(), "ana@example.com"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void savedProfileIsFoundByKeycloakId() {
    Usuario usuario = newUsuario(UUID.randomUUID(), "Ana Souza", "ana@example.com");

    Usuario saved = repository.save(usuario);

    assertThat(saved).isEqualTo(usuario);
    assertThat(repository.findByKeycloakId(usuario.keycloakId())).contains(usuario);
  }

  @Test
  void unknownKeycloakIdIsNotFound() {
    assertThat(repository.findByKeycloakId(UUID.randomUUID())).isEmpty();
  }

  @Test
  void secondSaveOfTheSameUserUpdatesInsteadOfDuplicating() {
    UUID keycloakId = UUID.randomUUID();
    Usuario first = repository.save(newUsuario(keycloakId, "Ana Souza", "ana@example.com"));

    // What a concurrent first access would send: another id and creation instant.
    Usuario second =
        repository.save(newUsuario(keycloakId, "Ana Souza Lima", "ana.lima@example.com"));

    assertThat(second.id()).isEqualTo(first.id());
    assertThat(second.criadoEm()).isEqualTo(first.criadoEm());
    assertThat(second.nome()).isEqualTo("Ana Souza Lima");
    assertThat(second.email()).isEqualTo("ana.lima@example.com");
    assertThat(second.estado()).isEqualTo(EstadoUsuario.ATIVO);
    assertThat(jdbc.sql("SELECT count(*) FROM usuario").query(Integer.class).single()).isEqualTo(1);
  }

  @Test
  void stateOfTheProfileIsUpdatedByKeycloakId() {
    UUID keycloakId = UUID.randomUUID();
    repository.save(newUsuario(keycloakId, "Ana Souza", "ana@example.com"));

    assertThat(repository.updateEstado(keycloakId, EstadoUsuario.BLOQUEADO)).isTrue();
    assertThat(repository.findByKeycloakId(keycloakId).orElseThrow().estado())
        .isEqualTo(EstadoUsuario.BLOQUEADO);

    // A later first access with the token (GET /api/iam/me) keeps the state.
    repository.save(newUsuario(keycloakId, "Ana Souza", "ana@example.com"));
    assertThat(repository.findByKeycloakId(keycloakId).orElseThrow().estado())
        .isEqualTo(EstadoUsuario.BLOQUEADO);

    assertThat(repository.updateEstado(keycloakId, EstadoUsuario.ATIVO)).isTrue();
    assertThat(repository.findByKeycloakId(keycloakId).orElseThrow().estado())
        .isEqualTo(EstadoUsuario.ATIVO);
  }

  @Test
  void stateOfAnAccountWithoutProfileCreatesNothing() {
    assertThat(repository.updateEstado(UUID.randomUUID(), EstadoUsuario.BLOQUEADO)).isFalse();
    assertThat(jdbc.sql("SELECT count(*) FROM usuario").query(Integer.class).single()).isZero();
  }

  private static Usuario newUsuario(UUID keycloakId, String nome, String email) {
    return Usuario.create(keycloakId, nome, email, Instant.parse("2026-11-30T12:00:00.123456Z"));
  }

  private static void insert(UUID id, UUID keycloakId, String email) {
    jdbc.sql(
            "INSERT INTO usuario (id, keycloak_id, nome, email, estado, criado_em)"
                + " VALUES (?, ?, 'Ana Souza', ?, 'ATIVO', now())")
        .params(id, keycloakId, email)
        .update();
  }
}
