package br.pucrs.eventflow.iam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.iam.application.CnpjDuplicadoException;
import br.pucrs.eventflow.iam.application.OrganizadorComResponsavel;
import br.pucrs.eventflow.iam.application.OrganizadorRepository;
import br.pucrs.eventflow.iam.application.Pagina;
import br.pucrs.eventflow.iam.application.SolicitacaoExistenteException;
import br.pucrs.eventflow.iam.application.UsuarioRepository;
import br.pucrs.eventflow.iam.domain.Cnpj;
import br.pucrs.eventflow.iam.domain.EstadoOrganizador;
import br.pucrs.eventflow.iam.domain.Organizador;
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

/** The {@code organizador} table (V3) and its repository, against a real PostgreSQL. */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class OrganizadorPersistenceIT {

  private static final Instant T0 = Instant.parse("2026-11-30T12:00:00Z");

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  private static ConfigurableApplicationContext service;
  private static OrganizadorRepository repository;
  private static UsuarioRepository usuarios;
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
                // Neither sessions nor the admin API are used here.
                "--KEYCLOAK_URL=http://localhost:8180",
                "--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa",
                "--REDIS_HOST=localhost",
                "--REDIS_PORT=6379",
                "--REDIS_PASSWORD=unused");
    repository = service.getBean(OrganizadorRepository.class);
    usuarios = service.getBean(UsuarioRepository.class);
    jdbc = service.getBean(JdbcClient.class);
  }

  @AfterAll
  static void stopService() {
    service.close();
  }

  @BeforeEach
  void emptyTables() {
    jdbc.sql("DELETE FROM organizador").update();
    jdbc.sql("DELETE FROM usuario").update();
  }

  @Test
  void migrationCreatesTheTableAfterTheUserOne() {
    assertThat(
            jdbc.sql("SELECT version FROM flyway_schema_history ORDER BY installed_rank")
                .query(String.class)
                .list())
        .containsExactly("1", "2", "3");
  }

  @Test
  void storedRequestIsReadBackWithItsPerson() {
    Usuario ana = usuario("Ana Souza");
    Organizador organizador = solicitar(ana, "11222333000181", T0);

    repository.insert(organizador);

    OrganizadorComResponsavel stored = repository.findById(organizador.id()).orElseThrow();
    assertThat(stored.organizador()).isEqualTo(organizador);
    assertThat(stored.responsavel().keycloakId()).isEqualTo(ana.keycloakId());
    assertThat(stored.responsavel().nome()).isEqualTo("Ana Souza");
    assertThat(stored.responsavel().email()).isEqualTo(ana.email());
    assertThat(repository.findByKeycloakId(ana.keycloakId())).contains(stored);
    assertThat(repository.findByKeycloakId(UUID.randomUUID())).isEmpty();
    assertThat(repository.findById(UUID.randomUUID())).isEmpty();
  }

  @Test
  void alphanumericCnpjIsStoredAsIs() {
    Organizador organizador = solicitar(usuario("Ana"), "12ABC34501DE35", T0);

    repository.insert(organizador);

    assertThat(repository.existsByCnpj(new Cnpj("12ABC34501DE35"))).isTrue();
    assertThat(repository.findById(organizador.id()).orElseThrow().organizador().cnpj().value())
        .isEqualTo("12ABC34501DE35");
  }

  @Test
  void repeatedCnpjIsReportedAsDuplicate() {
    repository.insert(solicitar(usuario("Ana"), "11222333000181", T0));

    assertThatThrownBy(() -> repository.insert(solicitar(usuario("Bruno"), "11222333000181", T0)))
        .isInstanceOf(CnpjDuplicadoException.class);
    assertThat(count()).isEqualTo(1);
    assertThat(repository.existsByCnpj(new Cnpj("11222333000181"))).isTrue();
    assertThat(repository.existsByCnpj(new Cnpj("04252011000110"))).isFalse();
  }

  @Test
  void secondRequestOfTheSamePersonIsReportedAsExisting() {
    Usuario ana = usuario("Ana");
    repository.insert(solicitar(ana, "11222333000181", T0));

    assertThatThrownBy(() -> repository.insert(solicitar(ana, "04252011000110", T0)))
        .isInstanceOf(SolicitacaoExistenteException.class);
    assertThat(count()).isEqualTo(1);
  }

  @Test
  void requestMustReferenceAnExistingUser() {
    Organizador orphan =
        Organizador.solicitar(UUID.randomUUID(), "Produtora", "11222333000181", "c", T0);

    assertThatThrownBy(() -> repository.insert(orphan))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  void decisionIsStoredOnlyFromTheExpectedState() {
    Organizador pendente = solicitar(usuario("Ana"), "11222333000181", T0);
    repository.insert(pendente);
    Organizador aprovado = pendente.aprovar(T0.plusSeconds(60));
    Organizador suspenso = pendente.suspender(T0.plusSeconds(61));

    assertThat(repository.updateDecision(aprovado, EstadoOrganizador.PENDENTE)).isTrue();
    // A concurrent decision read the request while it was still pending: it loses.
    assertThat(repository.updateDecision(suspenso, EstadoOrganizador.PENDENTE)).isFalse();

    Organizador stored = repository.findById(pendente.id()).orElseThrow().organizador();
    assertThat(stored.estado()).isEqualTo(EstadoOrganizador.APROVADO);
    assertThat(stored.decididoEm()).isEqualTo(T0.plusSeconds(60));
  }

  @Test
  void listFiltersByStateOldestFirst() {
    Organizador primeiro = solicitar(usuario("A"), "11222333000181", T0.plusSeconds(1));
    Organizador segundo = solicitar(usuario("B"), "04252011000110", T0.plusSeconds(2));
    Organizador aprovado = solicitar(usuario("C"), "60701190000104", T0);
    repository.insert(segundo);
    repository.insert(primeiro);
    repository.insert(aprovado);
    repository.updateDecision(aprovado.aprovar(T0.plusSeconds(10)), EstadoOrganizador.PENDENTE);

    Pagina<OrganizadorComResponsavel> pendentes =
        repository.list(EstadoOrganizador.PENDENTE, 0, 20);
    Pagina<OrganizadorComResponsavel> todos = repository.list(null, 0, 20);

    assertThat(pendentes.itens())
        .extracting(item -> item.organizador().id())
        .containsExactly(primeiro.id(), segundo.id());
    assertThat(pendentes.total()).isEqualTo(2);
    assertThat(todos.itens())
        .extracting(item -> item.organizador().id())
        .containsExactly(aprovado.id(), primeiro.id(), segundo.id());
    assertThat(repository.list(EstadoOrganizador.SUSPENSO, 0, 20).itens()).isEmpty();
  }

  @Test
  void listIsPaged() {
    repository.insert(solicitar(usuario("A"), "11222333000181", T0));
    repository.insert(solicitar(usuario("B"), "04252011000110", T0.plusSeconds(1)));
    Organizador terceiro = solicitar(usuario("C"), "60701190000104", T0.plusSeconds(2));
    repository.insert(terceiro);

    Pagina<OrganizadorComResponsavel> pagina = repository.list(null, 1, 2);

    assertThat(pagina.itens())
        .extracting(item -> item.organizador().id())
        .containsExactly(terceiro.id());
    assertThat(pagina.total()).isEqualTo(3);
    assertThat(pagina.page()).isEqualTo(1);
    assertThat(pagina.size()).isEqualTo(2);
    assertThat(pagina.totalPages()).isEqualTo(2);
  }

  @Test
  void decidedRowWithoutDecisionInstantIsRefusedByTheDatabase() {
    Organizador pendente = solicitar(usuario("Ana"), "11222333000181", T0);
    repository.insert(pendente);

    assertThatThrownBy(
            () ->
                jdbc.sql("UPDATE organizador SET estado = 'APROVADO' WHERE id = :id")
                    .param("id", pendente.id())
                    .update())
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private static Usuario usuario(String nome) {
    UUID keycloakId = UUID.randomUUID();
    return usuarios.save(Usuario.create(keycloakId, nome, keycloakId + "@example.com", T0));
  }

  private static Organizador solicitar(Usuario usuario, String cnpj, Instant when) {
    return Organizador.solicitar(
        usuario.id(), "Produtora " + usuario.nome(), cnpj, "contato", when);
  }

  private static long count() {
    return jdbc.sql("SELECT count(*) FROM organizador").query(Long.class).single();
  }
}
