package br.pucrs.eventflow.iam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.iam.application.AuditoriaFiltro;
import br.pucrs.eventflow.iam.application.AuditoriaRepository;
import br.pucrs.eventflow.iam.application.EventFeed;
import br.pucrs.eventflow.iam.application.Pagina;
import br.pucrs.eventflow.iam.application.RegistroAuditoria;
import br.pucrs.eventflow.iam.domain.AuditoriaCredencial;
import br.pucrs.eventflow.iam.domain.TipoAuditoria;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The audit trail in a real PostgreSQL migrated by Flyway: append-only table, idempotent import,
 * cursor and the search criteria of the auditoria-credenciais spec.
 *
 * <p>Records cannot be deleted between tests, so every test uses its own accounts and e-mails and
 * filters by them.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class AuditoriaPersistenceIT {

  private static final Instant T0 = Instant.parse("2026-11-30T12:00:00Z");

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  private static ConfigurableApplicationContext service;
  private static AuditoriaRepository repository;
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
                // Neither sessions nor the import of Keycloak events run here.
                "--KEYCLOAK_URL=http://localhost:8180",
                "--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa",
                "--KEYCLOAK_CLIENT_ID=eventflow-iam",
                "--KEYCLOAK_CLIENT_SECRET=unused",
                "--AUDITORIA_INTERVALO=1h",
                "--REDIS_HOST=localhost",
                "--REDIS_PORT=6379",
                "--REDIS_PASSWORD=unused");
    repository = service.getBean(AuditoriaRepository.class);
    jdbc = service.getBean(JdbcClient.class);
  }

  @AfterAll
  static void stopService() {
    service.close();
  }

  // --- Append only -------------------------------------------------------------------------

  @Test
  void updateIsRefusedAndTheRecordStaysTheSame() {
    UUID conta = UUID.randomUUID();
    repository.append(registro("e-" + conta, conta, TipoAuditoria.LOGIN, T0, Map.of()));

    assertThatThrownBy(
            () ->
                jdbc.sql("UPDATE auditoria_credencial SET tipo = 'LOGOUT' WHERE keycloak_id = :id")
                    .param("id", conta)
                    .update())
        .rootCause()
        .hasMessageContaining("append-only");

    assertThat(tipos(conta)).containsExactly("LOGIN");
  }

  @Test
  void deleteAndTruncateAreRefusedAndTheRecordsStay() {
    UUID conta = UUID.randomUUID();
    repository.append(registro("e-" + conta, conta, TipoAuditoria.LOGIN, T0, Map.of()));

    assertThatThrownBy(
            () ->
                jdbc.sql("DELETE FROM auditoria_credencial WHERE keycloak_id = :id")
                    .param("id", conta)
                    .update())
        .rootCause()
        .hasMessageContaining("append-only");
    assertThatThrownBy(() -> jdbc.sql("TRUNCATE auditoria_credencial").update())
        .rootCause()
        .hasMessageContaining("append-only");

    assertThat(tipos(conta)).containsExactly("LOGIN");
  }

  // --- Import --------------------------------------------------------------------------------

  @Test
  void sameEventOfTheProviderIsStoredOnce() {
    UUID conta = UUID.randomUUID();
    AuditoriaCredencial registro = registro("e-" + conta, conta, TipoAuditoria.LOGIN, T0, Map.of());

    assertThat(repository.append(registro)).isTrue();
    assertThat(repository.append(registro)).isFalse();

    assertThat(tipos(conta)).hasSize(1);
  }

  @Test
  void ipIsStoredAsInetAndAnInvalidOneBecomesNull() {
    UUID conta = UUID.randomUUID();
    repository.append(withIp(conta, "a", "172.17.0.1", T0));
    repository.append(withIp(conta, "b", "2001:db8::1", T0.plusSeconds(1)));
    repository.append(withIp(conta, "c", "not-an-ip", T0.plusSeconds(2)));
    repository.append(withIp(conta, "d", null, T0.plusSeconds(3)));

    assertThat(search(conta.toString(), null, null, null).itens())
        .extracting(RegistroAuditoria::ip)
        .containsExactly(null, null, "2001:db8::1", "172.17.0.1");
  }

  @Test
  void profileOfTheAccountIsLinkedWhenItExists() {
    UUID conta = UUID.randomUUID();
    UUID usuarioId = UUID.randomUUID();
    String email = conta + "@example.com";
    insertProfile(usuarioId, conta, email);

    repository.append(registro("e-" + conta, conta, TipoAuditoria.LOGOUT, T0, Map.of()));

    RegistroAuditoria registro = search(conta.toString(), null, null, null).itens().getFirst();
    assertThat(registro.usuarioId()).isEqualTo(usuarioId);
    assertThat(registro.keycloakId()).isEqualTo(conta);
    assertThat(registro.email()).isEqualTo(email);
    assertThat(
            jdbc.sql("SELECT usuario_id FROM auditoria_credencial WHERE keycloak_id = :id")
                .param("id", conta)
                .query(UUID.class)
                .single())
        .isEqualTo(usuarioId);
  }

  @Test
  void cursorStartsEmptyAndNeverMovesBack() {
    assertThat(repository.cursor(EventFeed.ADMIN)).isEmpty();

    repository.advanceCursor(EventFeed.ADMIN, T0.plusSeconds(10));
    repository.advanceCursor(EventFeed.ADMIN, T0);

    assertThat(repository.cursor(EventFeed.ADMIN)).contains(T0.plusSeconds(10));
    repository.advanceCursor(EventFeed.ADMIN, T0.plusMillis(10_001));
    assertThat(repository.cursor(EventFeed.ADMIN)).contains(T0.plusMillis(10_001));
  }

  // --- Search --------------------------------------------------------------------------------

  @Test
  void emailFindsEveryRecordOfTheAccountAndNoneOfOthers() {
    UUID conta = UUID.randomUUID();
    String email = "Conta-" + conta + "@Example.com";
    repository.append(
        registro("l-" + conta, conta, TipoAuditoria.LOGIN, T0, Map.of("email", email)));
    repository.append(
        registro(
            "p-" + conta,
            conta,
            TipoAuditoria.ALTERACAO_PAPEL,
            T0.plusSeconds(1),
            Map.of("operacao", "ATRIBUICAO", "papeis", List.of("ORGANIZADOR"))));
    repository.append(
        registro(
            "b-" + conta,
            conta,
            TipoAuditoria.BLOQUEIO,
            T0.plusSeconds(2),
            Map.of("motivo", "ADMIN")));
    UUID outra = UUID.randomUUID();
    repository.append(
        registro("o-" + outra, outra, TipoAuditoria.LOGIN, T0, Map.of("email", "x-" + email)));

    Pagina<RegistroAuditoria> pagina = search(email.toLowerCase(), null, null, null);

    assertThat(pagina.itens())
        .extracting(RegistroAuditoria::tipo)
        .containsExactly(
            TipoAuditoria.BLOQUEIO, TipoAuditoria.ALTERACAO_PAPEL, TipoAuditoria.LOGIN);
    assertThat(pagina.itens()).extracting(RegistroAuditoria::keycloakId).containsOnly(conta);
    // Records without an e-mail of their own show the one known for the account.
    assertThat(pagina.itens()).extracting(RegistroAuditoria::email).containsOnly(email);
    assertThat(pagina.itens().get(1).detalhes())
        .containsEntry("papeis", List.of("ORGANIZADOR"))
        .containsEntry("operacao", "ATRIBUICAO");
  }

  @Test
  void emailOfTheProfileFindsRecordsWithoutEmail() {
    UUID conta = UUID.randomUUID();
    String email = "perfil-" + conta + "@example.com";
    insertProfile(UUID.randomUUID(), conta, email);
    repository.append(registro("b-" + conta, conta, TipoAuditoria.BLOQUEIO, T0, Map.of()));

    assertThat(search(email, null, null, null).itens())
        .extracting(RegistroAuditoria::tipo)
        .containsExactly(TipoAuditoria.BLOQUEIO);
  }

  @Test
  void emailOfAnAttemptWithoutAccountFindsTheFailure() {
    String email = "ninguem-" + UUID.randomUUID() + "@example.com";
    repository.append(
        registro(
            "f-" + email,
            null,
            TipoAuditoria.FALHA_LOGIN,
            T0,
            Map.of("email", email, "erro", "user_not_found")));

    Pagina<RegistroAuditoria> pagina = search(email, null, null, null);

    assertThat(pagina.total()).isEqualTo(1);
    RegistroAuditoria falha = pagina.itens().getFirst();
    assertThat(falha.tipo()).isEqualTo(TipoAuditoria.FALHA_LOGIN);
    assertThat(falha.keycloakId()).isNull();
    assertThat(falha.usuarioId()).isNull();
    assertThat(falha.email()).isEqualTo(email);
  }

  @Test
  void idOfTheAccountOrOfTheProfileFindsOnlyItsRecords() {
    UUID conta = UUID.randomUUID();
    UUID usuarioId = UUID.randomUUID();
    repository.append(registro("a-" + conta, conta, TipoAuditoria.LOGIN, T0, Map.of()));
    // The profile is created after the first record, as with a user who logs in before /me.
    insertProfile(usuarioId, conta, conta + "@example.com");
    repository.append(
        registro("b-" + conta, conta, TipoAuditoria.LOGOUT, T0.plusSeconds(1), Map.of()));
    UUID outra = UUID.randomUUID();
    repository.append(registro("c-" + outra, outra, TipoAuditoria.LOGIN, T0, Map.of()));

    assertThat(search(conta.toString(), null, null, null).itens())
        .extracting(RegistroAuditoria::tipo)
        .containsExactly(TipoAuditoria.LOGOUT, TipoAuditoria.LOGIN);
    assertThat(search(usuarioId.toString(), null, null, null).itens())
        .hasSize(2)
        .extracting(RegistroAuditoria::usuarioId)
        .containsOnly(usuarioId);
  }

  @Test
  void typeAndPeriodCombineWithTheUser() {
    UUID conta = UUID.randomUUID();
    repository.append(registro("1-" + conta, conta, TipoAuditoria.FALHA_LOGIN, T0, Map.of()));
    repository.append(
        registro("2-" + conta, conta, TipoAuditoria.FALHA_LOGIN, T0.plusSeconds(60), Map.of()));
    repository.append(
        registro("3-" + conta, conta, TipoAuditoria.LOGIN, T0.plusSeconds(61), Map.of()));
    repository.append(
        registro("4-" + conta, conta, TipoAuditoria.FALHA_LOGIN, T0.plusSeconds(120), Map.of()));
    String id = conta.toString();

    assertThat(search(id, TipoAuditoria.FALHA_LOGIN, null, null).itens())
        .extracting(RegistroAuditoria::tipo)
        .containsOnly(TipoAuditoria.FALHA_LOGIN)
        .hasSize(3);
    // From inclusive, until exclusive.
    assertThat(search(id, null, T0.plusSeconds(60), T0.plusSeconds(120)).itens())
        .extracting(RegistroAuditoria::ocorridoEm)
        .containsExactly(T0.plusSeconds(61), T0.plusSeconds(60));
    assertThat(search(id, TipoAuditoria.FALHA_LOGIN, T0.plusSeconds(1), null).itens())
        .extracting(RegistroAuditoria::ocorridoEm)
        .containsExactly(T0.plusSeconds(120), T0.plusSeconds(60));
  }

  @Test
  void resultsComeLatestFirstInPages() {
    UUID conta = UUID.randomUUID();
    for (int i = 0; i < 3; i++) {
      repository.append(
          registro(i + "-" + conta, conta, TipoAuditoria.LOGIN, T0.plusSeconds(i), Map.of()));
    }
    AuditoriaFiltro filtro = new AuditoriaFiltro(conta.toString(), null, null, null);

    Pagina<RegistroAuditoria> primeira = repository.search(filtro, 0, 2);
    Pagina<RegistroAuditoria> segunda = repository.search(filtro, 1, 2);

    assertThat(primeira.itens())
        .extracting(RegistroAuditoria::ocorridoEm)
        .containsExactly(T0.plusSeconds(2), T0.plusSeconds(1));
    assertThat(segunda.itens()).extracting(RegistroAuditoria::ocorridoEm).containsExactly(T0);
    assertThat(segunda.total()).isEqualTo(3);
    assertThat(segunda.totalPages()).isEqualTo(2);
    assertThat(segunda.page()).isEqualTo(1);
    assertThat(segunda.size()).isEqualTo(2);
  }

  @Test
  void withoutCriteriaEveryRecordCounts() {
    UUID conta = UUID.randomUUID();
    repository.append(registro("x-" + conta, conta, TipoAuditoria.LOGIN, T0, Map.of()));

    Pagina<RegistroAuditoria> pagina =
        repository.search(new AuditoriaFiltro(null, null, null, null), 0, 100);

    assertThat(pagina.total()).isGreaterThanOrEqualTo(1);
    assertThat(pagina.itens())
        .isSortedAccordingTo((a, b) -> b.ocorridoEm().compareTo(a.ocorridoEm()));
  }

  // --- Helpers -------------------------------------------------------------------------------

  private static Pagina<RegistroAuditoria> search(
      String usuario, TipoAuditoria tipo, Instant de, Instant ate) {
    return repository.search(new AuditoriaFiltro(usuario, tipo, de, ate), 0, 100);
  }

  private static AuditoriaCredencial registro(
      String eventId,
      UUID conta,
      TipoAuditoria tipo,
      Instant quando,
      Map<String, Object> detalhes) {
    return new AuditoriaCredencial(eventId, conta, tipo, "10.0.0.1", detalhes, quando);
  }

  private static AuditoriaCredencial withIp(UUID conta, String suffix, String ip, Instant quando) {
    return new AuditoriaCredencial(
        suffix + "-" + conta, conta, TipoAuditoria.LOGIN, ip, Map.of(), quando);
  }

  private static List<String> tipos(UUID conta) {
    return jdbc.sql("SELECT tipo FROM auditoria_credencial WHERE keycloak_id = :id")
        .param("id", conta)
        .query(String.class)
        .list();
  }

  private static void insertProfile(UUID id, UUID conta, String email) {
    jdbc.sql(
            """
            INSERT INTO usuario (id, keycloak_id, nome, email, estado, criado_em)
            VALUES (:id, :conta, 'Ana Souza', :email, 'ATIVO', :criadoEm)
            """)
        .param("id", id)
        .param("conta", conta)
        .param("email", email)
        .param("criadoEm", T0.atOffset(ZoneOffset.UTC))
        .update();
  }
}
