package br.pucrs.eventflow.iam.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.keycloak.KeycloakEventSourceTest.MutableClock;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The service account token shared by the adapters of the Admin API (design D7 of US-16). */
class KeycloakAdminTokenTest {

  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  private static final String ISSUER = "http://localhost:8180/realms/eventflow";

  private final List<String> forms = new ArrayList<>();
  private HttpServer server;
  private MutableClock clock;
  private int status = 200;
  private String answer = "{\"access_token\":\"token-1\",\"expires_in\":300,\"scope\":\"x\"}";

  @BeforeEach
  void startFakeKeycloak() throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/realms/eventflow/protocol/openid-connect/token",
        exchange -> {
          forms.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          byte[] body = answer.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, body.length);
          exchange.getResponseBody().write(body);
          exchange.close();
        });
    server.start();
    clock = new MutableClock(NOW);
  }

  @AfterEach
  void stopFakeKeycloak() {
    server.stop(0);
  }

  @Test
  void asksByClientCredentialsWithTheAdminApiScope() {
    assertThat(token("iam-secret").get()).isEqualTo("token-1");

    assertThat(forms).hasSize(1);
    assertThat(forms.getFirst())
        .contains("grant_type=client_credentials")
        .contains("client_id=eventflow-iam")
        .contains("client_secret=iam-secret")
        .contains("scope=kc-admin-api");
  }

  @Test
  void reusesTheTokenUntilThirtySecondsBeforeItExpires() {
    KeycloakAdminToken token = token("iam-secret");
    token.get();
    clock.now = NOW.plusSeconds(269);
    token.get();
    assertThat(forms).hasSize(1);

    clock.now = NOW.plusSeconds(270);
    token.get();
    assertThat(forms).hasSize(2);
  }

  @Test
  void forgottenTokenIsAskedAgain() {
    KeycloakAdminToken token = token("iam-secret");
    token.get();
    token.forget();
    token.get();

    assertThat(forms).hasSize(2);
  }

  @Test
  void addressOfTheAdminApiComesFromTheInternalUrlAndTheIssuerPath() {
    assertThat(token("iam-secret").adminRealmUrl())
        .isEqualTo("http://localhost:" + server.getAddress().getPort() + "/admin/realms/eventflow");
  }

  @Test
  void missingSecretIsUnavailableWithoutCallingKeycloak() {
    assertThatThrownBy(() -> token(" ").get())
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("KEYCLOAK_CLIENT_SECRET");
    assertThat(forms).isEmpty();
  }

  @Test
  void refusedCredentialsAndAnswerWithoutTokenAreUnavailable() {
    status = 401;
    answer = "{\"error\":\"unauthorized_client\"}";
    assertThatThrownBy(() -> token("wrong").get())
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("client credentials");

    status = 200;
    answer = "{\"x\":1}";
    assertThatThrownBy(() -> token("iam-secret").get())
        .isInstanceOf(IdentityProviderUnavailableException.class)
        .hasMessageContaining("without a token");
  }

  @Test
  void unreachableKeycloakIsUnavailable() throws IOException {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }
    KeycloakAdminToken token =
        new KeycloakAdminToken(
            clock, "http://localhost:" + closedPort, ISSUER, "eventflow-iam", "iam-secret");

    assertThatThrownBy(token::get).isInstanceOf(IdentityProviderUnavailableException.class);
  }

  private KeycloakAdminToken token(String secret) {
    return new KeycloakAdminToken(
        clock,
        "http://localhost:" + server.getAddress().getPort() + "/",
        ISSUER,
        "eventflow-iam",
        secret);
  }
}
