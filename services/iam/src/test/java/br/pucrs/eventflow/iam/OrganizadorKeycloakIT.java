package br.pucrs.eventflow.iam;

import static br.pucrs.eventflow.iam.KeycloakTestRealm.REALM_PATH;
import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.iam.KeycloakTestAccounts.Account;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The accreditation of US-15 end to end: real Keycloak with the realm of the repository (and its
 * service account permissions), PostgreSQL and the IAM, with real access tokens. Approving and
 * suspending must change the ORGANIZADOR role in Keycloak and, so, in the next token.
 *
 * <p>As in SessaoKeycloakIT, Keycloak has a fixed public address (the issuer of the tokens) and the
 * IAM reaches it through another one.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class OrganizadorKeycloakIT {

  private static final int KEYCLOAK_PORT = freePort();
  private static final String PUBLIC_URL = "http://localhost:" + KEYCLOAK_PORT;
  private static final String INTERNAL_URL = "http://127.0.0.1:" + KEYCLOAK_PORT;
  private static final String ADMIN_BASE = "/api/iam/admin/organizadores";

  @Container static final GenericContainer<?> KEYCLOAK = keycloakWithFixedHostname();

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  private static final KeycloakTestAccounts ACCOUNTS = new KeycloakTestAccounts(PUBLIC_URL);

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
                // Sessions are not used here; Redis is only reached when one starts.
                "--REDIS_HOST=localhost",
                "--REDIS_PORT=6379",
                "--REDIS_PASSWORD=unused");
    admin = ACCOUNTS.create("Admin");
    ACCOUNTS.grant(admin, "ADMIN");
  }

  @AfterAll
  static void stopIam() {
    service.close();
  }

  @Test
  void approvalGivesAndSuspensionTakesTheOrganizerRole() throws Exception {
    Account produtora = ACCOUNTS.create("Produtora");
    String cnpj = "11.222.333/0001-81";

    // The producer asks: pending, and still without the role.
    HttpResponse<String> requested = solicitar(produtora, cnpj);
    assertThat(requested.statusCode()).as(requested.body()).isEqualTo(201);
    JsonNode solicitacao = json.readTree(requested.body());
    String id = solicitacao.path("id").asString();
    assertThat(solicitacao.path("estado").asString()).isEqualTo("PENDENTE");
    assertThat(solicitacao.path("cnpj").asString()).isEqualTo("11222333000181");
    assertThat(solicitacao.path("decididoEm").isNull()).isTrue();
    assertThat(ACCOUNTS.realmRoles(produtora)).contains("CLIENTE").doesNotContain("ORGANIZADOR");

    // Only an Admin reviews: the producer's own token is refused, and nothing changes.
    String produtoraToken = ACCOUNTS.accessToken(produtora);
    assertThat(call("GET", ADMIN_BASE, produtoraToken, null).statusCode()).isEqualTo(403);
    assertThat(call("POST", ADMIN_BASE + "/" + id + "/aprovar", produtoraToken, null).statusCode())
        .isEqualTo(403);
    assertThat(ACCOUNTS.realmRoles(produtora)).doesNotContain("ORGANIZADOR");

    // The Admin finds it among the pending ones, with the person who asked.
    String adminToken = ACCOUNTS.accessToken(admin);
    HttpResponse<String> pendentes =
        call("GET", ADMIN_BASE + "?estado=PENDENTE&size=100", adminToken, null);
    assertThat(pendentes.statusCode()).as(pendentes.body()).isEqualTo(200);
    JsonNode item = itemWithId(json.readTree(pendentes.body()), id);
    assertThat(item.path("responsavel").path("email").asString()).isEqualTo(produtora.email());
    assertThat(item.path("responsavel").path("nome").asString()).isEqualTo("Produtora Teste");

    // Approval: the role is in Keycloak and in the next token.
    HttpResponse<String> approved =
        call("POST", ADMIN_BASE + "/" + id + "/aprovar", adminToken, null);
    assertThat(approved.statusCode()).as(approved.body()).isEqualTo(200);
    assertThat(json.readTree(approved.body()).path("estado").asString()).isEqualTo("APROVADO");
    assertThat(ACCOUNTS.realmRoles(produtora)).contains("ORGANIZADOR");
    String organizerToken = ACCOUNTS.accessToken(produtora);
    assertThat(ACCOUNTS.tokenRoles(organizerToken)).contains("ORGANIZADOR");
    HttpResponse<String> mine = call("GET", "/api/iam/organizadores/me", organizerToken, null);
    assertThat(json.readTree(mine.body()).path("estado").asString()).isEqualTo("APROVADO");
    assertThat(json.readTree(mine.body()).path("decididoEm").isNull()).isFalse();

    // An organizer is still not an Admin.
    assertThat(
            call("POST", ADMIN_BASE + "/" + id + "/suspender", organizerToken, null).statusCode())
        .isEqualTo(403);

    // Approving again is a conflict and changes nothing.
    HttpResponse<String> twice = call("POST", ADMIN_BASE + "/" + id + "/aprovar", adminToken, null);
    assertThat(twice.statusCode()).isEqualTo(409);
    assertThat(json.readTree(twice.body()).path("codigo").asString())
        .isEqualTo("TRANSICAO_INVALIDA");

    // Suspension: the role leaves Keycloak, so the next token cannot publish events.
    HttpResponse<String> suspended =
        call("POST", ADMIN_BASE + "/" + id + "/suspender", adminToken, null);
    assertThat(suspended.statusCode()).as(suspended.body()).isEqualTo(200);
    assertThat(json.readTree(suspended.body()).path("estado").asString()).isEqualTo("SUSPENSO");
    assertThat(ACCOUNTS.realmRoles(produtora)).doesNotContain("ORGANIZADOR");
    assertThat(ACCOUNTS.tokenRoles(ACCOUNTS.accessToken(produtora)))
        .contains("CLIENTE")
        .doesNotContain("ORGANIZADOR");

    // A suspended organizer can be approved again.
    HttpResponse<String> reapproved =
        call("POST", ADMIN_BASE + "/" + id + "/aprovar", adminToken, null);
    assertThat(reapproved.statusCode()).isEqualTo(200);
    assertThat(ACCOUNTS.realmRoles(produtora)).contains("ORGANIZADOR");
  }

  @Test
  void suspendingAPendingRequestLeavesThePersonWithoutTheRole() throws Exception {
    Account produtora = ACCOUNTS.create("Pendente");
    HttpResponse<String> requested = solicitar(produtora, "12.abc.345/01de-35");
    assertThat(requested.statusCode()).as(requested.body()).isEqualTo(201);
    String id = json.readTree(requested.body()).path("id").asString();

    HttpResponse<String> suspended =
        call("POST", ADMIN_BASE + "/" + id + "/suspender", ACCOUNTS.accessToken(admin), null);

    assertThat(suspended.statusCode()).as(suspended.body()).isEqualTo(200);
    assertThat(json.readTree(suspended.body()).path("cnpj").asString()).isEqualTo("12ABC34501DE35");
    assertThat(ACCOUNTS.realmRoles(produtora)).doesNotContain("ORGANIZADOR");
  }

  @Test
  void cnpjIsValidatedAndCannotRepeat() throws Exception {
    Account first = ACCOUNTS.create("Primeira");
    Account second = ACCOUNTS.create("Segunda");
    assertThat(solicitar(first, "60701190000104").statusCode()).isEqualTo(201);

    HttpResponse<String> repeated = solicitar(second, "60.701.190/0001-04");
    HttpResponse<String> invalid = solicitar(second, "60.701.190/0001-05");

    assertThat(repeated.statusCode()).isEqualTo(409);
    assertThat(json.readTree(repeated.body()).path("codigo").asString())
        .isEqualTo("CNPJ_DUPLICADO");
    assertThat(invalid.statusCode()).isEqualTo(400);
    assertThat(json.readTree(invalid.body()).path("codigo").asString()).isEqualTo("CNPJ_INVALIDO");
    HttpResponse<String> none =
        call("GET", "/api/iam/organizadores/me", ACCOUNTS.accessToken(second), null);
    assertThat(none.statusCode()).isEqualTo(404);
  }

  private HttpResponse<String> solicitar(Account account, String cnpj) throws Exception {
    String body =
        json.writeValueAsString(
            Map.of(
                "razaoSocial",
                "Produtora " + account.email(),
                "cnpj",
                cnpj,
                "contato",
                "51 99999-0000"));
    return call("POST", "/api/iam/organizadores", ACCOUNTS.accessToken(account), body);
  }

  private HttpResponse<String> call(String method, String path, String token, String body)
      throws Exception {
    String port = service.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + token)
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
    if (body != null) {
      request.header("Content-Type", "application/json");
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static JsonNode itemWithId(JsonNode pagina, String id) {
    for (JsonNode item : pagina.path("itens")) {
      if (id.equals(item.path("id").asString())) {
        assertThat(item.path("estado").asString()).isEqualTo("PENDENTE");
        return item;
      }
    }
    throw new AssertionError("Request " + id + " not listed in " + pagina);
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
