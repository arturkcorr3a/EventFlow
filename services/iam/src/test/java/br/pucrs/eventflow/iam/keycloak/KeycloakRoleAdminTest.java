package br.pucrs.eventflow.iam.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.domain.Papel;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Requests sent to the Keycloak Admin API and how failures are translated (design D5 of US-15). */
class KeycloakRoleAdminTest {

  private static final UUID ACCOUNT = UUID.fromString("f3b1c3d2-0000-4000-8000-000000000001");
  private static final String ROLE =
      "{\"id\":\"role-id-1\",\"name\":\"ORGANIZADOR\",\"composite\":false,\"clientRole\":false}";

  private final List<Request> requests = new ArrayList<>();
  private final Map<String, Integer> statusByPath = new HashMap<>();
  private HttpServer server;

  /** A request received by the fake Keycloak. */
  record Request(
      String method, String path, String authorization, String contentType, String body) {}

  @BeforeEach
  void startFakeKeycloak() throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String path = exchange.getRequestURI().getPath();
          requests.add(
              new Request(
                  exchange.getRequestMethod(),
                  path,
                  exchange.getRequestHeaders().getFirst("Authorization"),
                  exchange.getRequestHeaders().getFirst("Content-Type"),
                  new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
          String body =
              path.endsWith("/token")
                  ? "{\"access_token\":\"admin-token\",\"expires_in\":60}"
                  : path.endsWith("/roles/ORGANIZADOR") ? ROLE : "";
          int status = statusByPath.getOrDefault(path, body.isEmpty() ? 204 : 200);
          byte[] response = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, response.length == 0 ? -1 : response.length);
          if (response.length > 0) {
            exchange.getResponseBody().write(response);
          }
          exchange.close();
        });
    server.start();
  }

  @AfterEach
  void stopFakeKeycloak() {
    server.stop(0);
  }

  @Test
  void grantAddsTheRealmRoleWithTheServiceAccountToken() {
    roleAdmin("test-secret").grant(ACCOUNT, Papel.ORGANIZADOR);

    assertThat(requests).hasSize(3);
    Request token = requests.get(0);
    assertThat(token.method()).isEqualTo("POST");
    assertThat(token.path()).isEqualTo("/realms/eventflow/protocol/openid-connect/token");
    assertThat(token.contentType()).startsWith("application/x-www-form-urlencoded");
    assertThat(token.body())
        .contains("grant_type=client_credentials")
        .contains("client_id=eventflow-iam")
        .contains("client_secret=test-secret")
        .contains("scope=kc-admin-api");

    Request role = requests.get(1);
    assertThat(role.method()).isEqualTo("GET");
    assertThat(role.path()).isEqualTo("/admin/realms/eventflow/roles/ORGANIZADOR");
    assertThat(role.authorization()).isEqualTo("Bearer admin-token");

    Request mapping = requests.get(2);
    assertThat(mapping.method()).isEqualTo("POST");
    assertThat(mapping.path())
        .isEqualTo("/admin/realms/eventflow/users/" + ACCOUNT + "/role-mappings/realm");
    assertThat(mapping.authorization()).isEqualTo("Bearer admin-token");
    assertThat(mapping.contentType()).startsWith("application/json");
    assertThat(mapping.body())
        .contains("\"id\":\"role-id-1\"")
        .contains("\"name\":\"ORGANIZADOR\"");
    assertThat(mapping.body()).startsWith("[").endsWith("]");
  }

  @Test
  void revokeDeletesTheRealmRoleMapping() {
    roleAdmin("test-secret").revoke(ACCOUNT, Papel.ORGANIZADOR);

    Request mapping = requests.get(2);
    assertThat(mapping.method()).isEqualTo("DELETE");
    assertThat(mapping.path())
        .isEqualTo("/admin/realms/eventflow/users/" + ACCOUNT + "/role-mappings/realm");
    assertThat(mapping.body()).contains("\"name\":\"ORGANIZADOR\"");
  }

  @Test
  void refusedTokenIsUnavailable() {
    statusByPath.put("/realms/eventflow/protocol/openid-connect/token", 401);

    assertThatThrownBy(() -> roleAdmin("wrong").grant(ACCOUNT, Papel.ORGANIZADOR))
        .isInstanceOf(IdentityProviderUnavailableException.class);
    assertThat(requests).hasSize(1);
  }

  @Test
  void serverErrorOnTheMappingIsUnavailable() {
    statusByPath.put("/admin/realms/eventflow/users/" + ACCOUNT + "/role-mappings/realm", 500);

    assertThatThrownBy(() -> roleAdmin("test-secret").revoke(ACCOUNT, Papel.ORGANIZADOR))
        .isInstanceOf(IdentityProviderUnavailableException.class);
  }

  @Test
  void forbiddenRoleReadIsUnavailable() {
    statusByPath.put("/admin/realms/eventflow/roles/ORGANIZADOR", 403);

    assertThatThrownBy(() -> roleAdmin("test-secret").grant(ACCOUNT, Papel.ORGANIZADOR))
        .isInstanceOf(IdentityProviderUnavailableException.class);
    assertThat(requests).hasSize(2);
  }

  @Test
  void unreachableKeycloakIsUnavailable() throws IOException {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }
    KeycloakRoleAdmin roleAdmin =
        new KeycloakRoleAdmin(
            "http://localhost:" + closedPort,
            "http://localhost:8180/realms/eventflow",
            "eventflow-iam",
            "test-secret");

    assertThatThrownBy(() -> roleAdmin.grant(ACCOUNT, Papel.ORGANIZADOR))
        .isInstanceOf(IdentityProviderUnavailableException.class);
  }

  @Test
  void missingSecretIsUnavailableWithoutCallingKeycloak() {
    assertThatThrownBy(() -> roleAdmin("").grant(ACCOUNT, Papel.ORGANIZADOR))
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("KEYCLOAK_CLIENT_SECRET");
    assertThat(requests).isEmpty();
  }

  private KeycloakRoleAdmin roleAdmin(String secret) {
    // The issuer is the public address; Keycloak is reached through the internal one (trailing
    // slash on purpose).
    return new KeycloakRoleAdmin(
        "http://localhost:" + server.getAddress().getPort() + "/",
        "http://localhost:8180/realms/eventflow",
        "eventflow-iam",
        secret);
  }
}
