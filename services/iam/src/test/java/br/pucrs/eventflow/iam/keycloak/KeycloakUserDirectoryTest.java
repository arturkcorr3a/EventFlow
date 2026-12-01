package br.pucrs.eventflow.iam.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.domain.ContaUsuario;
import br.pucrs.eventflow.iam.domain.EstadoUsuario;
import br.pucrs.eventflow.iam.domain.Papel;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Requests sent to the Admin API for the accounts and how answers become accounts (US-16). */
class KeycloakUserDirectoryTest {

  private static final String ADMIN = "/admin/realms/eventflow";
  private static final UUID MARIA = UUID.fromString("0dfe15ef-0776-42bc-bcaf-b85128889487");
  private static final UUID OPERADOR = UUID.fromString("1dfe15ef-0776-42bc-bcaf-b85128889487");
  private static final String USERS =
      """
      [{"id":"0dfe15ef-0776-42bc-bcaf-b85128889487","username":"maria@example.com",
        "firstName":"Maria","lastName":"Silveira Prado","email":"maria@example.com",
        "enabled":true,"createdTimestamp":1,"access":{"manage":true}},
       {"id":"1dfe15ef-0776-42bc-bcaf-b85128889487","username":"operador01","enabled":false}]
      """;

  private final List<Request> requests = new ArrayList<>();
  private final Map<String, Answer> answers = new HashMap<>();
  private HttpServer server;
  private KeycloakUserDirectory directory;

  /** A request received by the fake Keycloak; the query is decoded. */
  record Request(String method, String path, Map<String, String> query, String auth, String body) {}

  record Answer(int status, String body) {}

  @BeforeEach
  void startFakeKeycloak() throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String path = exchange.getRequestURI().getRawPath();
          requests.add(
              new Request(
                  exchange.getRequestMethod(),
                  path,
                  query(exchange.getRequestURI().getRawQuery()),
                  exchange.getRequestHeaders().getFirst("Authorization"),
                  new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
          Answer answer =
              answers.getOrDefault(exchange.getRequestMethod() + " " + path, new Answer(204, ""));
          byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(answer.status(), body.length == 0 ? -1 : body.length);
          if (body.length > 0) {
            exchange.getResponseBody().write(body);
          }
          exchange.close();
        });
    server.start();
    answers.put(
        "POST /realms/eventflow/protocol/openid-connect/token",
        new Answer(200, "{\"access_token\":\"admin-token\",\"expires_in\":300}"));
    answers.put("GET " + ADMIN + "/users", new Answer(200, USERS));
    answers.put("GET " + ADMIN + "/users/count", new Answer(200, "3"));
    answers.put(
        "GET " + ADMIN + "/users/" + MARIA + "/role-mappings/realm/composite",
        new Answer(
            200,
            "[{\"name\":\"default-roles-eventflow\"},{\"name\":\"offline_access\"},"
                + "{\"name\":\"CLIENTE\"},{\"name\":\"ADMIN\"}]"));
    answers.put(
        "GET " + ADMIN + "/users/" + OPERADOR + "/role-mappings/realm/composite",
        new Answer(200, "[{\"name\":\"OPERADOR\"},{\"name\":\"CLIENTE\"}]"));
    directory = directoryAt("http://localhost:" + server.getAddress().getPort());
  }

  @AfterEach
  void stopFakeKeycloak() {
    server.stop(0);
  }

  @Test
  void searchWrapsEachWordAndAsksForThePage() {
    List<ContaUsuario> contas = directory.search("  maria  prado ", 40, 20);

    Request search = request("GET", ADMIN + "/users");
    assertThat(search.auth()).isEqualTo("Bearer admin-token");
    assertThat(search.query())
        .containsEntry("search", "*maria* *prado*")
        .containsEntry("briefRepresentation", "true")
        .containsEntry("first", "40")
        .containsEntry("max", "20");
    assertThat(contas)
        .containsExactly(
            new ContaUsuario(
                MARIA,
                "Maria Silveira Prado",
                "maria@example.com",
                EstadoUsuario.ATIVO,
                List.of(Papel.CLIENTE, Papel.ADMIN)),
            new ContaUsuario(
                OPERADOR,
                "operador01",
                null,
                EstadoUsuario.BLOQUEADO,
                List.of(Papel.CLIENTE, Papel.OPERADOR)));
  }

  @Test
  void searchTextIsEncodedSoThatPlusSignsReachKeycloak() {
    directory.search("ana+teste@example.com", 0, 20);

    assertThat(request("GET", ADMIN + "/users").query())
        .containsEntry("search", "*ana+teste@example.com*");
  }

  @Test
  void blankSearchListsEveryAccount() {
    directory.search(" ", 0, 20);
    directory.count(null);

    assertThat(request("GET", ADMIN + "/users").query()).doesNotContainKey("search");
    assertThat(request("GET", ADMIN + "/users/count").query()).doesNotContainKey("search");
  }

  @Test
  void countUsesTheSameSearch() {
    assertThat(directory.count("Maria")).isEqualTo(3);
    assertThat(request("GET", ADMIN + "/users/count").query()).containsEntry("search", "*Maria*");
  }

  @Test
  void searchTextDropsTheSyntaxOfKeycloak() {
    assertThat(KeycloakUserDirectory.searchText("\"maria\" pra*do")).isEqualTo("*maria* *prado*");
    assertThat(KeycloakUserDirectory.searchText("* \"\"")).isNull();
    assertThat(KeycloakUserDirectory.searchText(null)).isNull();
  }

  @Test
  void findReadsTheAccountAndItsRoles() {
    answers.put(
        "GET " + ADMIN + "/users/" + MARIA,
        new Answer(200, USERS.substring(USERS.indexOf('{'), USERS.indexOf("},") + 1)));

    assertThat(directory.find(MARIA))
        .hasValueSatisfying(
            conta -> {
              assertThat(conta.nome()).isEqualTo("Maria Silveira Prado");
              assertThat(conta.papeis()).containsExactly(Papel.CLIENTE, Papel.ADMIN);
            });
  }

  @Test
  void missingAccountIsEmpty() {
    UUID unknown = UUID.randomUUID();
    answers.put("GET " + ADMIN + "/users/" + unknown, new Answer(404, "{\"error\":\"x\"}"));

    assertThat(directory.find(unknown)).isEmpty();
  }

  @Test
  void setEnabledSendsOnlyTheFlag() {
    directory.setEnabled(MARIA, false);
    directory.setEnabled(MARIA, true);

    List<Request> puts =
        requests.stream().filter(request -> request.method().equals("PUT")).toList();
    assertThat(puts).hasSize(2);
    assertThat(puts.get(0).path()).isEqualTo(ADMIN + "/users/" + MARIA);
    assertThat(puts.get(0).body()).isEqualTo("{\"enabled\":false}");
    assertThat(puts.get(1).body()).isEqualTo("{\"enabled\":true}");
    assertThat(puts.get(0).auth()).isEqualTo("Bearer admin-token");
  }

  @Test
  void logoutEndsTheSessionsOfTheAccount() {
    directory.logout(MARIA);

    Request logout = request("POST", ADMIN + "/users/" + MARIA + "/logout");
    assertThat(logout.auth()).isEqualTo("Bearer admin-token");
  }

  @Test
  void tokenIsReusedAcrossCalls() {
    directory.count(null);
    directory.logout(MARIA);

    assertThat(requests.stream().filter(request -> request.path().endsWith("/token")).count())
        .isEqualTo(1);
  }

  @Test
  void serverErrorIsUnavailable() {
    answers.put("PUT " + ADMIN + "/users/" + MARIA, new Answer(500, "{}"));

    assertThatThrownBy(() -> directory.setEnabled(MARIA, false))
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("500");
  }

  @Test
  void missingAccountOutsideFindIsUnavailable() {
    answers.put("POST " + ADMIN + "/users/" + MARIA + "/logout", new Answer(404, "{}"));

    assertThatThrownBy(() -> directory.logout(MARIA))
        .isInstanceOf(IdentityProviderUnavailableException.class);
  }

  @Test
  void unreadableAnswerIsUnavailable() {
    answers.put("GET " + ADMIN + "/users/count", new Answer(200, "{\"x\":1}"));

    assertThatThrownBy(() -> directory.count(null))
        .isInstanceOf(IdentityProviderUnavailableException.class);
  }

  @Test
  void tokenRefusedByTheAdminApiIsForgotten() {
    answers.put("GET " + ADMIN + "/users/count", new Answer(401, "{}"));
    assertThatThrownBy(() -> directory.count(null))
        .isInstanceOf(IdentityProviderUnavailableException.class);

    answers.put("GET " + ADMIN + "/users/count", new Answer(200, "0"));
    directory.count(null);

    assertThat(requests.stream().filter(request -> request.path().endsWith("/token")).count())
        .isEqualTo(2);
  }

  @Test
  void unreachableKeycloakIsUnavailable() throws IOException {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }

    assertThatThrownBy(() -> directoryAt("http://localhost:" + closedPort).count(null))
        .isInstanceOf(IdentityProviderUnavailableException.class);
  }

  private KeycloakUserDirectory directoryAt(String keycloakUrl) {
    return new KeycloakUserDirectory(
        new KeycloakAdminToken(
            Clock.systemUTC(),
            keycloakUrl,
            "http://localhost:8180/realms/eventflow",
            "eventflow-iam",
            "iam-secret"));
  }

  private Request request(String method, String path) {
    return requests.stream()
        .filter(request -> request.method().equals(method) && request.path().equals(path))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No " + method + " " + path + " in " + requests));
  }

  private static Map<String, String> query(String raw) {
    if (raw == null || raw.isEmpty()) {
      return Map.of();
    }
    return Arrays.stream(raw.split("&"))
        .map(pair -> pair.split("=", 2))
        .collect(
            Collectors.toMap(
                pair -> URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                pair -> pair.length > 1 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "",
                (first, second) -> second));
  }
}
