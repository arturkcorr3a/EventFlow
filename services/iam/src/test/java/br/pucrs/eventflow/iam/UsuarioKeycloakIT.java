package br.pucrs.eventflow.iam;

import static br.pucrs.eventflow.iam.KeycloakTestRealm.REALM_PATH;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.REDIRECT_URI;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.codeFrom;
import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.iam.KeycloakTestAccounts.Account;
import br.pucrs.eventflow.iam.KeycloakTestRealm.Browser;
import br.pucrs.eventflow.iam.KeycloakTestRealm.Pkce;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The user management of US-16 end to end: real Keycloak with the realm of the repository (and the
 * permissions of its service account), PostgreSQL, Redis and the IAM, with real access tokens and
 * sessions started through the login form. Blocking must refuse the login and the renewal of the
 * sessions, and every change must reach the audit trail of US-17.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class UsuarioKeycloakIT {

  private static final String REDIS_PASSWORD = "redis-test";
  private static final int KEYCLOAK_PORT = freePort();
  private static final String PUBLIC_URL = "http://localhost:" + KEYCLOAK_PORT;
  private static final String INTERNAL_URL = "http://127.0.0.1:" + KEYCLOAK_PORT;
  private static final String BASE = "/api/iam/admin/usuarios";
  private static final Duration WAIT = Duration.ofSeconds(30);

  @Container static final GenericContainer<?> KEYCLOAK = keycloakWithFixedHostname();

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:8.10-alpine"))
          .withCommand("redis-server", "--requirepass", REDIS_PASSWORD)
          .withExposedPorts(6379);

  private static final KeycloakTestAccounts ACCOUNTS = new KeycloakTestAccounts(PUBLIC_URL);
  private static final KeycloakTestRealm REALM = new KeycloakTestRealm(PUBLIC_URL);

  private static ConfigurableApplicationContext service;
  private static Account admin;

  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();

  @BeforeAll
  static void startIam() throws Exception {
    service =
        new SpringApplicationBuilder(IamApplication.class)
            .run(
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=" + PUBLIC_URL + REALM_PATH,
                "--KEYCLOAK_JWK_SET_URI="
                    + INTERNAL_URL
                    + REALM_PATH
                    + "/protocol/openid-connect/certs",
                "--KEYCLOAK_URL=" + INTERNAL_URL,
                "--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa",
                "--KEYCLOAK_CLIENT_ID=eventflow-iam",
                "--KEYCLOAK_CLIENT_SECRET=" + KeycloakTestAccounts.IAM_CLIENT_SECRET,
                "--AUDITORIA_INTERVALO=1s",
                "--REDIS_HOST=" + REDIS.getHost(),
                "--REDIS_PORT=" + REDIS.getMappedPort(6379),
                "--REDIS_PASSWORD=" + REDIS_PASSWORD);
    admin = ACCOUNTS.create("Admin");
    ACCOUNTS.grant(admin, "ADMIN");
  }

  @AfterAll
  static void stopIam() {
    service.close();
  }

  // --- Search --------------------------------------------------------------------------------

  @Test
  void searchByPartOfTheNameByNameAndSurnameAndByEmailWithPagination() throws Exception {
    String tag = "x" + UUID.randomUUID().toString().substring(0, 8);
    Account maria =
        ACCOUNTS.create("Maria", "Silveira Prado " + tag, "maria." + tag + "@example.com");
    Account joao = ACCOUNTS.create("Joao", "Pradolino " + tag, "joao." + tag + "@exemplo.org");
    final Account souza = ACCOUNTS.create("Maria", "Souza " + tag, "carla." + tag + "@example.com");
    String token = ACCOUNTS.accessToken(admin);

    // Part of the last name; the account never opened its profile and is still found.
    assertThat(ids(search(token, "ilveir " + tag, 0, 20))).containsExactly(maria.id().toString());

    // Every word must match: only Maria has both "maria" and "prado".
    assertThat(ids(search(token, "maria prado " + tag, 0, 20)))
        .containsExactly(maria.id().toString());

    // E-mail, in upper case.
    assertThat(ids(search(token, joao.email().toUpperCase(), 0, 20)))
        .containsExactly(joao.id().toString());

    // Pagination over the three accounts of the tag.
    JsonNode first = search(token, tag, 0, 2);
    JsonNode second = search(token, tag, 1, 2);
    assertThat(first.path("total").asLong()).isEqualTo(3);
    assertThat(first.path("totalPages").asInt()).isEqualTo(2);
    assertThat(ids(first)).hasSize(2);
    assertThat(second.path("page").asInt()).isEqualTo(1);
    assertThat(second.path("size").asInt()).isEqualTo(2);
    assertThat(ids(second)).hasSize(1).doesNotContainAnyElementsOf(ids(first));
    List<String> all = new ArrayList<>(ids(first));
    all.addAll(ids(second));
    assertThat(all)
        .containsExactlyInAnyOrder(
            maria.id().toString(), joao.id().toString(), souza.id().toString());

    // What each account shows.
    JsonNode item = search(token, maria.email(), 0, 20).path("itens").get(0);
    assertThat(item.path("nome").asString()).isEqualTo("Maria Silveira Prado " + tag);
    assertThat(item.path("email").asString()).isEqualTo(maria.email());
    assertThat(item.path("estado").asString()).isEqualTo("ATIVO");
    assertThat(strings(item.path("papeis"))).containsExactly("CLIENTE");

    // Technical accounts of clients, such as the service account of the IAM, are left out.
    assertThat(search(token, "service-account", 0, 20).path("total").asLong()).isZero();

    assertThat(call("GET", BASE + "?size=101", token).statusCode()).isEqualTo(400);
  }

  // --- Roles ---------------------------------------------------------------------------------

  @Test
  void adminGivesAndTakesOperatorAndAdmin() throws Exception {
    Account pessoa = ACCOUNTS.create("Pessoa");
    String token = ACCOUNTS.accessToken(admin);
    String papeis = BASE + "/" + pessoa.id() + "/papeis/";

    assertThat(call("PUT", papeis + "OPERADOR", token).statusCode()).isEqualTo(204);
    assertThat(call("PUT", papeis + "OPERADOR", token).statusCode()).isEqualTo(204);
    assertThat(ACCOUNTS.tokenRoles(ACCOUNTS.accessToken(pessoa))).contains("OPERADOR");
    assertThat(call("DELETE", papeis + "OPERADOR", token).statusCode()).isEqualTo(204);
    assertThat(ACCOUNTS.tokenRoles(ACCOUNTS.accessToken(pessoa))).doesNotContain("OPERADOR");

    assertThat(call("PUT", papeis + "ADMIN", token).statusCode()).isEqualTo(204);
    assertThat(ACCOUNTS.realmRoles(pessoa)).contains("ADMIN");
    assertThat(call("DELETE", papeis + "ADMIN", token).statusCode()).isEqualTo(204);
    assertThat(ACCOUNTS.realmRoles(pessoa)).doesNotContain("ADMIN");
  }

  @Test
  void organizerAndClientRolesAreNotManagedHere() throws Exception {
    Account pessoa = ACCOUNTS.create("Credenciada");
    String token = ACCOUNTS.accessToken(admin);

    HttpResponse<String> organizer =
        call("PUT", BASE + "/" + pessoa.id() + "/papeis/ORGANIZADOR", token);
    HttpResponse<String> client =
        call("DELETE", BASE + "/" + pessoa.id() + "/papeis/CLIENTE", token);

    assertThat(organizer.statusCode()).isEqualTo(422);
    assertThat(codigo(organizer)).isEqualTo("PAPEL_NAO_GERENCIAVEL");
    assertThat(client.statusCode()).isEqualTo(422);
    assertThat(ACCOUNTS.realmRoles(pessoa)).contains("CLIENTE").doesNotContain("ORGANIZADOR");

    HttpResponse<String> unknown =
        call("PUT", BASE + "/" + UUID.randomUUID() + "/papeis/OPERADOR", token);
    assertThat(unknown.statusCode()).isEqualTo(404);
    assertThat(codigo(unknown)).isEqualTo("USUARIO_NAO_ENCONTRADO");
  }

  @Test
  void adminCannotTakeTheirOwnAdminRoleNorBlockThemselves() throws Exception {
    String token = ACCOUNTS.accessToken(admin);

    HttpResponse<String> ownRole = call("DELETE", BASE + "/" + admin.id() + "/papeis/ADMIN", token);
    HttpResponse<String> ownBlock = call("POST", BASE + "/" + admin.id() + "/bloquear", token);

    assertThat(ownRole.statusCode()).isEqualTo(409);
    assertThat(codigo(ownRole)).isEqualTo("PROPRIA_CONTA");
    assertThat(ownBlock.statusCode()).isEqualTo(409);
    assertThat(codigo(ownBlock)).isEqualTo("PROPRIA_CONTA");
    assertThat(ACCOUNTS.realmRoles(admin)).contains("ADMIN");
    assertThat(ACCOUNTS.passwordGrant(admin).statusCode()).isEqualTo(200);
  }

  @Test
  void onlyAdminsManageAccounts() throws Exception {
    Account operador = ACCOUNTS.create("Operador");
    ACCOUNTS.grant(operador, "OPERADOR");
    Account cliente = ACCOUNTS.create("Cliente");
    String operadorToken = ACCOUNTS.accessToken(operador);
    String clienteToken = ACCOUNTS.accessToken(cliente);

    assertThat(call("GET", BASE, null).statusCode()).isEqualTo(401);
    assertThat(call("GET", BASE, operadorToken).statusCode()).isEqualTo(403);
    assertThat(call("POST", BASE + "/" + cliente.id() + "/bloquear", operadorToken).statusCode())
        .isEqualTo(403);
    assertThat(
            call("PUT", BASE + "/" + cliente.id() + "/papeis/OPERADOR", clienteToken).statusCode())
        .isEqualTo(403);

    assertThat(ACCOUNTS.passwordGrant(cliente).statusCode()).isEqualTo(200);
    assertThat(ACCOUNTS.realmRoles(cliente)).doesNotContain("OPERADOR");
  }

  // --- Blocking ------------------------------------------------------------------------------

  @Test
  void blockingRefusesLoginAndRenewalAndUnblockingNeedsANewLogin() throws Exception {
    Account pessoa = ACCOUNTS.create("Bloqueada");
    String earlierToken = ACCOUNTS.accessToken(pessoa);
    // The profile exists (first access) and two sessions are open in the IAM.
    assertThat(call("GET", "/api/iam/me", earlierToken).statusCode()).isEqualTo(200);
    final String renewedAfterBlock = startSession(pessoa);
    final String renewedAfterUnblock = startSession(pessoa);
    ACCOUNTS.grant(pessoa, "OPERADOR");
    String token = ACCOUNTS.accessToken(admin);

    assertThat(call("POST", BASE + "/" + pessoa.id() + "/bloquear", token).statusCode())
        .isEqualTo(204);

    // No login, by the form or by any grant.
    HttpResponse<String> form =
        REALM.login(new Browser(), Pkce.create(), pessoa.email(), KeycloakTestRealm.PASSWORD);
    assertThat(form.statusCode()).isEqualTo(200);
    assertThat(ACCOUNTS.passwordGrant(pessoa).statusCode()).isEqualTo(400);
    // The open session no longer renews, and its cookie is cleared.
    HttpResponse<String> renewal = renew(renewedAfterBlock);
    assertThat(renewal.statusCode()).isEqualTo(401);
    assertThat(renewal.headers().firstValue("Set-Cookie").orElse("")).contains("Max-Age=0");
    // The profile is marked, and the search shows the account blocked, with its roles.
    assertThat(estado(pessoa)).isEqualTo("BLOQUEADO");
    JsonNode item = search(token, pessoa.email(), 0, 20).path("itens").get(0);
    assertThat(item.path("estado").asString()).isEqualTo("BLOQUEADO");
    assertThat(strings(item.path("papeis"))).containsExactly("CLIENTE", "OPERADOR");
    // The access token issued before is still accepted until it expires.
    assertThat(call("GET", "/api/iam/me", earlierToken).statusCode()).isEqualTo(200);
    // Blocking again changes nothing.
    assertThat(call("POST", BASE + "/" + pessoa.id() + "/bloquear", token).statusCode())
        .isEqualTo(204);

    assertThat(call("POST", BASE + "/" + pessoa.id() + "/desbloquear", token).statusCode())
        .isEqualTo(204);

    assertThat(ACCOUNTS.passwordGrant(pessoa).statusCode()).isEqualTo(200);
    assertThat(estado(pessoa)).isEqualTo("ATIVO");
    assertThat(search(token, pessoa.email(), 0, 20).path("itens").get(0).path("estado").asString())
        .isEqualTo("ATIVO");
    // The sessions ended by the block do not come back.
    assertThat(renew(renewedAfterUnblock).statusCode()).isEqualTo(401);
  }

  @Test
  void blockingAnAccountWithoutProfileCreatesNone() throws Exception {
    Account pessoa = ACCOUNTS.create("SemPerfil");

    assertThat(
            call("POST", BASE + "/" + pessoa.id() + "/bloquear", ACCOUNTS.accessToken(admin))
                .statusCode())
        .isEqualTo(204);

    assertThat(ACCOUNTS.passwordGrant(pessoa).statusCode()).isEqualTo(400);
    assertThat(
            jdbc()
                .sql("SELECT count(*) FROM usuario WHERE keycloak_id = :id")
                .param("id", pessoa.id())
                .query(Long.class)
                .single())
        .isZero();
  }

  // --- Audit trail ---------------------------------------------------------------------------

  @Test
  void roleChangesAndBlockingReachTheAuditTrail() throws Exception {
    Account pessoa = ACCOUNTS.create("Auditada");
    String token = ACCOUNTS.accessToken(admin);
    String id = pessoa.id().toString();

    call("PUT", BASE + "/" + id + "/papeis/OPERADOR", token);
    call("DELETE", BASE + "/" + id + "/papeis/OPERADOR", token);
    call("POST", BASE + "/" + id + "/bloquear", token);
    call("POST", BASE + "/" + id + "/desbloquear", token);
    // A role change after the unblock: once it is imported, so is the unblock.
    call("PUT", BASE + "/" + id + "/papeis/ADMIN", token);

    List<JsonNode> records =
        awaitAudit(
            id,
            token,
            found -> found.stream().filter(r -> tipo(r).equals("ALTERACAO_PAPEL")).count() >= 3);

    List<JsonNode> operador =
        records.stream()
            .filter(r -> tipo(r).equals("ALTERACAO_PAPEL"))
            .filter(r -> strings(r.path("detalhes").path("papeis")).equals(List.of("OPERADOR")))
            .toList();
    assertThat(operador)
        .extracting(r -> r.path("detalhes").path("operacao").asString())
        .containsExactlyInAnyOrder("ATRIBUICAO", "REMOCAO");
    List<JsonNode> bloqueios = records.stream().filter(r -> tipo(r).equals("BLOQUEIO")).toList();
    assertThat(bloqueios).hasSize(1);
    assertThat(bloqueios.getFirst().path("detalhes").path("motivo").asString()).isEqualTo("ADMIN");
  }

  // --- Helpers -------------------------------------------------------------------------------

  private JsonNode search(String token, String busca, int page, int size) throws Exception {
    HttpResponse<String> response =
        call(
            "GET",
            BASE
                + "?busca="
                + URLEncoder.encode(busca, StandardCharsets.UTF_8)
                + "&page="
                + page
                + "&size="
                + size,
            token);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return json.readTree(response.body());
  }

  private List<JsonNode> awaitAudit(String id, String token, Predicate<List<JsonNode>> done)
      throws Exception {
    Instant deadline = Instant.now().plus(WAIT);
    List<JsonNode> records = List.of();
    while (Instant.now().isBefore(deadline)) {
      HttpResponse<String> response =
          call("GET", "/api/iam/admin/auditoria?size=100&usuario=" + id, token);
      assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
      records = new ArrayList<>();
      json.readTree(response.body()).path("itens").forEach(records::add);
      if (done.test(records)) {
        return records;
      }
      Thread.sleep(500);
    }
    throw new AssertionError("Audit records of " + id + " did not arrive: " + records);
  }

  /** Logs in through the form and starts a session in the IAM; returns the session cookie. */
  private String startSession(Account account) throws Exception {
    Pkce pkce = Pkce.create();
    String code =
        codeFrom(REALM.login(new Browser(), pkce, account.email(), KeycloakTestRealm.PASSWORD));
    HttpResponse<String> started =
        sessao(
            "/api/iam/sessao",
            json.writeValueAsString(
                Map.of("code", code, "codeVerifier", pkce.verifier(), "redirectUri", REDIRECT_URI)),
            null);
    assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
    String header = started.headers().firstValue("Set-Cookie").orElseThrow();
    return header.substring("eventflow_sessao=".length()).split(";", 2)[0];
  }

  private HttpResponse<String> renew(String cookie) throws Exception {
    return sessao("/api/iam/sessao/renovacao", null, cookie);
  }

  private HttpResponse<String> sessao(String path, String body, String cookie) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(iamUrl() + path))
            .POST(
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
    if (body != null) {
      request.header("Content-Type", "application/json");
    }
    if (cookie != null) {
      request.header("Cookie", "eventflow_sessao=" + cookie);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> call(String method, String path, String token) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(iamUrl() + path))
            .method(method, HttpRequest.BodyPublishers.noBody());
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static String estado(Account account) {
    return jdbc()
        .sql("SELECT estado FROM usuario WHERE keycloak_id = :id")
        .param("id", account.id())
        .query(String.class)
        .single();
  }

  private static JdbcClient jdbc() {
    return service.getBean(JdbcClient.class);
  }

  private String codigo(HttpResponse<String> response) {
    return json.readTree(response.body()).path("codigo").asString();
  }

  private static String tipo(JsonNode record) {
    return record.path("tipo").asString();
  }

  private static List<String> ids(JsonNode pagina) {
    List<String> ids = new ArrayList<>();
    pagina.path("itens").forEach(item -> ids.add(item.path("id").asString()));
    return ids;
  }

  private static List<String> strings(JsonNode array) {
    List<String> values = new ArrayList<>();
    array.forEach(value -> values.add(value.asString()));
    return values;
  }

  private static String iamUrl() {
    return "http://localhost:" + service.getEnvironment().getProperty("local.server.port");
  }

  /** Keycloak bound to a known host port, so that its public address can be set before start. */
  private static GenericContainer<?> keycloakWithFixedHostname() {
    GenericContainer<?> keycloak = KeycloakTestRealm.container().withEnv("KC_HOSTNAME", PUBLIC_URL);
    keycloak.setPortBindings(List.of(KEYCLOAK_PORT + ":8080"));
    return keycloak;
  }

  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
