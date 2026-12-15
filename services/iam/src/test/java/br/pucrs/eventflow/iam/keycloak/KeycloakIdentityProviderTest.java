package br.pucrs.eventflow.iam.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.InvalidSessionException;
import br.pucrs.eventflow.iam.application.ProviderTokens;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/** Requests sent to the Keycloak endpoints and how their answers are translated. */
class KeycloakIdentityProviderTest {

  private static final String SUB = "f3b1c3d2-0000-4000-8000-000000000001";
  private static final String TOKENS =
      """
      {"access_token":"access-1","expires_in":300,"refresh_token":"refresh-1",
       "refresh_expires_in":1800,"token_type":"Bearer","scope":"openid"}
      """;

  private final List<Request> requests = new ArrayList<>();
  private final JwtDecoder jwtDecoder = mock(JwtDecoder.class);
  private HttpServer server;
  private int status;
  private String body;

  /** A request received by the fake Keycloak. */
  record Request(String path, String contentType, Map<String, String> form) {}

  @BeforeEach
  void startFakeKeycloak() throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
          requests.add(
              new Request(
                  exchange.getRequestURI().getPath(),
                  exchange.getRequestHeaders().getFirst("Content-Type"),
                  parseForm(raw)));
          byte[] response = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, response.length == 0 ? -1 : response.length);
          if (response.length > 0) {
            exchange.getResponseBody().write(response);
          }
          exchange.close();
        });
    server.start();
    answer(200, TOKENS);
    when(jwtDecoder.decode("access-1"))
        .thenReturn(Jwt.withTokenValue("access-1").header("alg", "RS256").subject(SUB).build());
  }

  @AfterEach
  void stopFakeKeycloak() {
    server.stop(0);
  }

  @Test
  void exchangeCodeSendsTheCodeAndVerifierAsTheSpaClient() {
    ProviderTokens tokens =
        provider().exchangeCode("code-1", "verifier-1", "http://localhost:5173/auth/callback");

    Request request = requests.getFirst();
    assertThat(request.path()).isEqualTo("/realms/eventflow/protocol/openid-connect/token");
    assertThat(request.contentType()).startsWith("application/x-www-form-urlencoded");
    assertThat(request.form())
        .containsEntry("grant_type", "authorization_code")
        .containsEntry("client_id", "eventflow-spa")
        .containsEntry("code", "code-1")
        .containsEntry("code_verifier", "verifier-1")
        .containsEntry("redirect_uri", "http://localhost:5173/auth/callback")
        .doesNotContainKey("client_secret");
    assertThat(tokens)
        .isEqualTo(
            new ProviderTokens(
                "access-1", Duration.ofMinutes(5), "refresh-1", Duration.ofMinutes(30), SUB));
  }

  @Test
  void refreshSendsTheRefreshToken() {
    ProviderTokens tokens = provider().refresh("refresh-0");

    Request request = requests.getFirst();
    assertThat(request.path()).isEqualTo("/realms/eventflow/protocol/openid-connect/token");
    assertThat(request.form())
        .containsEntry("grant_type", "refresh_token")
        .containsEntry("client_id", "eventflow-spa")
        .containsEntry("refresh_token", "refresh-0");
    assertThat(tokens.refreshToken()).isEqualTo("refresh-1");
  }

  @Test
  void logoutSendsTheRefreshToken() {
    answer(204, "");

    provider().logout("refresh-1");

    Request request = requests.getFirst();
    assertThat(request.path()).isEqualTo("/realms/eventflow/protocol/openid-connect/logout");
    assertThat(request.form())
        .containsEntry("client_id", "eventflow-spa")
        .containsEntry("refresh_token", "refresh-1");
  }

  @Test
  void invalidGrantMeansInvalidSession() {
    answer(400, "{\"error\":\"invalid_grant\",\"error_description\":\"Code not valid\"}");

    assertThatThrownBy(() -> provider().exchangeCode("used", "verifier", "http://spa/cb"))
        .isInstanceOf(InvalidSessionException.class);
    assertThatThrownBy(() -> provider().refresh("revoked"))
        .isInstanceOf(InvalidSessionException.class);
  }

  @Test
  void serverErrorMeansUnavailable() {
    answer(503, "");

    assertThatThrownBy(() -> provider().refresh("refresh-1"))
        .isInstanceOf(IdentityProviderUnavailableException.class);
  }

  @Test
  void refusedConnectionMeansUnavailable() throws IOException {
    int closedPort;
    try (ServerSocket socket = new ServerSocket(0)) {
      closedPort = socket.getLocalPort();
    }
    KeycloakIdentityProvider provider =
        new KeycloakIdentityProvider(
            jwtDecoder,
            "http://localhost:" + closedPort,
            "http://localhost:8180/realms/eventflow",
            "eventflow-spa");

    assertThatThrownBy(() -> provider.refresh("refresh-1"))
        .isInstanceOf(IdentityProviderUnavailableException.class);
  }

  private KeycloakIdentityProvider provider() {
    return new KeycloakIdentityProvider(
        jwtDecoder,
        // Trailing slash on purpose: the base address must not end up with "//realms".
        "http://localhost:" + server.getAddress().getPort() + "/",
        "http://localhost:8180/realms/eventflow",
        "eventflow-spa");
  }

  private void answer(int status, String body) {
    this.status = status;
    this.body = body;
  }

  private static Map<String, String> parseForm(String raw) {
    if (raw.isEmpty()) {
      return Map.of();
    }
    return Arrays.stream(raw.split("&"))
        .map(pair -> pair.split("=", 2))
        .collect(
            Collectors.toMap(
                pair -> decode(pair[0]), pair -> pair.length > 1 ? decode(pair[1]) : ""));
  }

  private static String decode(String value) {
    return URLDecoder.decode(value, StandardCharsets.UTF_8);
  }
}
