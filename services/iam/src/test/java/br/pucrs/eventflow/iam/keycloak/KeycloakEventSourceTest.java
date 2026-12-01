package br.pucrs.eventflow.iam.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.domain.AdminEvent;
import br.pucrs.eventflow.iam.domain.UserEvent;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Requests sent to the Admin API of Keycloak and how the events are read from its answers. */
class KeycloakEventSourceTest {

  private static final String USER = "cc0b9a62-dd53-48b6-b454-850e9845af27";
  private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");

  private final List<Request> requests = new ArrayList<>();
  private final Map<String, Answer> answers = new LinkedHashMap<>();
  private HttpServer server;
  private KeycloakEventSource source;
  private MutableClock clock;

  /** A request received by the fake Keycloak. */
  record Request(String path, Map<String, String> query, Map<String, String> form, String auth) {}

  record Answer(int status, String body) {}

  @BeforeEach
  void startFakeKeycloak() throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          String path = exchange.getRequestURI().getPath();
          requests.add(
              new Request(
                  path,
                  parse(exchange.getRequestURI().getRawQuery()),
                  parse(raw),
                  exchange.getRequestHeaders().getFirst("Authorization")));
          Answer answer = answers.getOrDefault(path, new Answer(404, "{}"));
          byte[] response = answer.body().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(answer.status(), response.length);
          exchange.getResponseBody().write(response);
          exchange.close();
        });
    server.start();
    clock = new MutableClock(NOW);
    source = sourceAt("http://localhost:" + server.getAddress().getPort());
    answers.put(
        "/realms/eventflow/protocol/openid-connect/token",
        new Answer(200, "{\"access_token\":\"admin-token\",\"expires_in\":300}"));
    answers.put("/admin/realms/eventflow/events", new Answer(200, "[]"));
    answers.put("/admin/realms/eventflow/admin-events", new Answer(200, "[]"));
  }

  @AfterEach
  void stopFakeKeycloak() {
    server.stop(0);
  }

  @Test
  void asksForTokenWithTheAdminApiScopeAndForTheEventsOldestFirst() {
    source.userEvents(Instant.ofEpochMilli(1796093384003L), 100, 50);

    Request token = requests.getFirst();
    assertThat(token.path()).isEqualTo("/realms/eventflow/protocol/openid-connect/token");
    assertThat(token.form())
        .containsEntry("grant_type", "client_credentials")
        .containsEntry("client_id", "eventflow-iam")
        .containsEntry("client_secret", "iam-secret")
        .containsEntry("scope", "kc-admin-api");
    Request events = requests.get(1);
    assertThat(events.path()).isEqualTo("/admin/realms/eventflow/events");
    assertThat(events.auth()).isEqualTo("Bearer admin-token");
    assertThat(events.query())
        .containsEntry("direction", "asc")
        .containsEntry("first", "100")
        .containsEntry("max", "50")
        .containsEntry("dateFrom", "1796093384003");
  }

  @Test
  void withoutCursorAsksFromTheOldestEvent() {
    source.adminEvents(null, 0, 100);

    Request events = requests.get(1);
    assertThat(events.path()).isEqualTo("/admin/realms/eventflow/admin-events");
    assertThat(events.query()).doesNotContainKey("dateFrom");
  }

  @Test
  void reusesTheTokenUntilShortlyBeforeItExpires() {
    source.userEvents(null, 0, 100);
    source.adminEvents(null, 0, 100);
    clock.now = NOW.plusSeconds(269);
    source.userEvents(null, 0, 100);
    assertThat(tokenRequests()).isEqualTo(1);

    clock.now = NOW.plusSeconds(271);
    source.userEvents(null, 0, 100);
    assertThat(tokenRequests()).isEqualTo(2);
  }

  @Test
  void readsUserEvents() {
    answers.put(
        "/admin/realms/eventflow/events",
        new Answer(
            200,
            """
            [{"id":"e1","time":1796093383962,"type":"LOGIN","userId":"%s",
              "ipAddress":"172.17.0.1","clientId":"eventflow-spa","sessionId":"s",
              "details":{"username":"ana@example.com","auth_method":"openid-connect"}},
             {"id":"e2","time":1796093384061,"type":"LOGIN_ERROR","ipAddress":"172.17.0.1",
              "error":"user_not_found","details":{"username":"ninguem@example.com"}},
             {"id":"e3","time":1796093384100,"type":"LOGOUT","userId":"not-a-uuid"}]
            """
                .formatted(USER)));

    List<UserEvent> events = source.userEvents(null, 0, 100);

    assertThat(events).hasSize(3);
    UserEvent login = events.getFirst();
    assertThat(login.id()).isEqualTo("e1");
    assertThat(login.time()).isEqualTo(Instant.ofEpochMilli(1796093383962L));
    assertThat(login.type()).isEqualTo("LOGIN");
    assertThat(login.userId()).isEqualTo(UUID.fromString(USER));
    assertThat(login.ipAddress()).isEqualTo("172.17.0.1");
    assertThat(login.clientId()).isEqualTo("eventflow-spa");
    assertThat(login.details()).containsEntry("username", "ana@example.com");
    assertThat(events.get(1).userId()).isNull();
    assertThat(events.get(1).error()).isEqualTo("user_not_found");
    assertThat(events.get(2).userId()).isNull();
    assertThat(events.get(2).details()).isEmpty();
  }

  @Test
  void readsAdminEventsWithTheRolesAndTheEnabledFlagOfTheRepresentation() {
    answers.put(
        "/admin/realms/eventflow/admin-events",
        new Answer(
            200,
            """
            [{"id":"a1","time":1796093384132,"operationType":"CREATE",
              "resourceType":"REALM_ROLE_MAPPING",
              "resourcePath":"users/%1$s/role-mappings/realm",
              "authDetails":{"userId":"admin-1","ipAddress":"10.0.0.5"},
              "representation":"[{\\"id\\":\\"r\\",\\"name\\":\\"ORGANIZADOR\\"},{\\"name\\":\\"OPERADOR\\"}]"},
             {"id":"a2","time":1796093384205,"operationType":"UPDATE","resourceType":"USER",
              "resourcePath":"users/%1$s","authDetails":{"userId":"admin-1"},
              "representation":"{\\"enabled\\":false}",
              "details":{"previous_enabled":"true","updated_enabled":"false"}},
             {"id":"a3","time":1796093384300,"operationType":"ACTION","resourceType":"USER",
              "resourcePath":"users/%1$s/reset-password","representation":"not json"}]
            """
                .formatted(USER)));

    List<AdminEvent> events = source.adminEvents(null, 0, 100);

    AdminEvent role = events.getFirst();
    assertThat(role.operationType()).isEqualTo("CREATE");
    assertThat(role.resourceType()).isEqualTo("REALM_ROLE_MAPPING");
    assertThat(role.resourcePath()).isEqualTo("users/" + USER + "/role-mappings/realm");
    assertThat(role.roleNames()).containsExactly("ORGANIZADOR", "OPERADOR");
    assertThat(role.representationEnabled()).isNull();
    assertThat(role.authorId()).isEqualTo("admin-1");
    assertThat(role.ipAddress()).isEqualTo("10.0.0.5");
    AdminEvent disable = events.get(1);
    assertThat(disable.representationEnabled()).isFalse();
    assertThat(disable.details()).containsEntry("updated_enabled", "false");
    AdminEvent reset = events.get(2);
    assertThat(reset.roleNames()).isEmpty();
    assertThat(reset.representationEnabled()).isNull();
    assertThat(reset.ipAddress()).isNull();
  }

  @Test
  void refusedClientCredentialsMakeTheProviderUnavailable() {
    answers.put(
        "/realms/eventflow/protocol/openid-connect/token",
        new Answer(401, "{\"error\":\"unauthorized_client\"}"));

    assertThatThrownBy(() -> source.userEvents(null, 0, 100))
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("client credentials");
  }

  @Test
  void tokenRefusedByTheAdminApiIsForgottenAndAskedAgain() {
    answers.put("/admin/realms/eventflow/events", new Answer(401, "{}"));

    assertThatThrownBy(() -> source.userEvents(null, 0, 100))
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("401");

    answers.put("/admin/realms/eventflow/events", new Answer(200, "[]"));
    source.userEvents(null, 0, 100);
    assertThat(tokenRequests()).isEqualTo(2);
  }

  @Test
  void serverErrorAndUnreadableAnswersMakeTheProviderUnavailable() {
    answers.put("/admin/realms/eventflow/admin-events", new Answer(500, "{}"));
    assertThatThrownBy(() -> source.adminEvents(null, 0, 100))
        .isInstanceOf(IdentityProviderUnavailableException.class);

    answers.put("/admin/realms/eventflow/events", new Answer(200, "[{\"type\":\"LOGIN\"}]"));
    assertThatThrownBy(() -> source.userEvents(null, 0, 100))
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("could not be read");

    answers.put("/realms/eventflow/protocol/openid-connect/token", new Answer(200, "{\"x\":1}"));
    KeycloakEventSource fresh = sourceAt("http://localhost:" + server.getAddress().getPort());
    assertThatThrownBy(() -> fresh.userEvents(null, 0, 100))
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("without a token");
  }

  @Test
  void withoutSecretKeycloakIsNotCalled() {
    KeycloakEventSource withoutSecret =
        new KeycloakEventSource(
            JsonMapper.builder().build(),
            clock,
            "http://localhost:" + server.getAddress().getPort(),
            "http://localhost:8180/realms/eventflow",
            "eventflow-iam",
            "");

    assertThatThrownBy(() -> withoutSecret.userEvents(null, 0, 100))
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("KEYCLOAK_CLIENT_SECRET");
    assertThat(requests).isEmpty();
  }

  @Test
  void unreachableKeycloakMakesTheProviderUnavailable() throws IOException {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }
    KeycloakEventSource unreachable = sourceAt("http://localhost:" + closedPort);

    assertThatThrownBy(() -> unreachable.userEvents(null, 0, 100))
        .isInstanceOf(IdentityProviderUnavailableException.class);
  }

  private KeycloakEventSource sourceAt(String keycloakUrl) {
    return new KeycloakEventSource(
        JsonMapper.builder().build(),
        clock,
        keycloakUrl + "/",
        "http://localhost:8180/realms/eventflow",
        "eventflow-iam",
        "iam-secret");
  }

  private long tokenRequests() {
    return requests.stream().filter(request -> request.path().endsWith("/token")).count();
  }

  private static Map<String, String> parse(String raw) {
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

  /** A clock the test moves forward. */
  static final class MutableClock extends Clock {

    Instant now;

    MutableClock(Instant now) {
      this.now = now;
    }

    @Override
    public ZoneOffset getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
