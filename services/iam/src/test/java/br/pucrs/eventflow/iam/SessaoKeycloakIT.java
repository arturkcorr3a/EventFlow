package br.pucrs.eventflow.iam;

import static br.pucrs.eventflow.iam.KeycloakTestRealm.PASSWORD;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.REALM_PATH;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.REDIRECT_URI;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.codeFrom;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.hasForm;
import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.iam.KeycloakTestRealm.Browser;
import br.pucrs.eventflow.iam.KeycloakTestRealm.Pkce;
import br.pucrs.eventflow.iam.domain.TokenSessao;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The session of US-13 end to end: login in a real Keycloak with the realm of the repository, code
 * redeemed by the IAM, renewal and logout, with real Redis and PostgreSQL.
 *
 * <p>As in the Docker Compose environment, Keycloak has a fixed public address ({@code
 * KC_HOSTNAME}, the issuer of the tokens, used by the browser) and the IAM reaches it through
 * another one ({@code 127.0.0.1} here, {@code keycloak:8080} in Compose).
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class SessaoKeycloakIT {

  private static final String REDIS_PASSWORD = "redis-test";
  private static final int KEYCLOAK_PORT = freePort();
  private static final String PUBLIC_URL = "http://localhost:" + KEYCLOAK_PORT;
  private static final String INTERNAL_URL = "http://127.0.0.1:" + KEYCLOAK_PORT;
  private static final String ISSUER = PUBLIC_URL + REALM_PATH;

  @Container static final GenericContainer<?> KEYCLOAK = keycloakWithFixedHostname();

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:8.10-alpine"))
          .withCommand("redis-server", "--requirepass", REDIS_PASSWORD)
          .withExposedPorts(6379);

  private static final KeycloakTestRealm REALM = new KeycloakTestRealm(PUBLIC_URL);

  private static ConfigurableApplicationContext service;
  private static StringRedisTemplate redis;

  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();

  @BeforeAll
  static void startIam() {
    service =
        new SpringApplicationBuilder(IamApplication.class)
            .run(
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                "--KEYCLOAK_JWK_SET_URI="
                    + INTERNAL_URL
                    + REALM_PATH
                    + "/protocol/openid-connect/certs",
                "--KEYCLOAK_URL=" + INTERNAL_URL,
                "--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa",
                "--KEYCLOAK_CLIENT_ID=eventflow-iam",
                "--KEYCLOAK_CLIENT_SECRET=unused",
                "--REDIS_HOST=" + REDIS.getHost(),
                "--REDIS_PORT=" + REDIS.getMappedPort(6379),
                "--REDIS_PASSWORD=" + REDIS_PASSWORD);
    redis = service.getBean(StringRedisTemplate.class);
  }

  @AfterAll
  static void stopIam() {
    service.close();
  }

  @Test
  void sessionLivesThroughRenewalAndEndsAtLogout() throws Exception {
    String email = REALM.registeredUser();
    Browser browser = new Browser();
    Pkce pkce = Pkce.create();
    String code = codeFrom(REALM.login(browser, pkce, email, PASSWORD));

    // The IAM, not the SPA, redeems the code, through the internal address.
    HttpResponse<String> started =
        iam(
            "POST",
            "/api/iam/sessao",
            json.writeValueAsString(
                Map.of("code", code, "codeVerifier", pkce.verifier(), "redirectUri", REDIRECT_URI)),
            null);
    assertThat(started.statusCode()).as(started.body()).isEqualTo(200);
    JsonNode accessToken = payload(json.readTree(started.body()).path("accessToken").asString());
    assertThat(accessToken.path("exp").asLong() - accessToken.path("iat").asLong()).isEqualTo(300);
    assertThat(accessToken.path("iss").asString()).isEqualTo(ISSUER);
    assertThat(json.readTree(started.body()).path("expiresIn").asLong()).isEqualTo(300);
    String cookie = sessionCookie(started);
    Long ttl = redis.getExpire("iam:refresh:" + new TokenSessao(cookie).hash());
    assertThat(ttl).isPositive().isLessThanOrEqualTo(1800);

    HttpResponse<String> renewed = iam("POST", "/api/iam/sessao/renovacao", null, cookie);
    assertThat(renewed.statusCode()).as(renewed.body()).isEqualTo(200);
    String renewedCookie = sessionCookie(renewed);
    String renewedAccessToken = json.readTree(renewed.body()).path("accessToken").asString();
    assertThat(me(renewedAccessToken).statusCode()).isEqualTo(200);

    // While the session lives, Keycloak logs the browser in without asking for the password.
    assertThat(REALM.authorize(browser, Pkce.create()).statusCode()).isEqualTo(302);

    HttpResponse<String> logout = iam("DELETE", "/api/iam/sessao", null, renewedCookie);
    assertThat(logout.statusCode()).isEqualTo(204);
    assertThat(redis.keys("iam:refresh:*")).isEmpty();

    assertThat(iam("POST", "/api/iam/sessao/renovacao", null, renewedCookie).statusCode())
        .isEqualTo(401);
    HttpResponse<String> nextLogin = REALM.authorize(browser, Pkce.create());
    assertThat(nextLogin.statusCode()).isEqualTo(200);
    assertThat(hasForm(nextLogin.body(), "kc-form-login")).isTrue();
  }

  @Test
  void codeRedeemedWithAnotherVerifierStartsNoSession() throws Exception {
    String email = REALM.registeredUser();
    String code = codeFrom(REALM.login(new Browser(), Pkce.create(), email, PASSWORD));

    HttpResponse<String> response =
        iam(
            "POST",
            "/api/iam/sessao",
            json.writeValueAsString(
                Map.of(
                    "code",
                    code,
                    "codeVerifier",
                    Pkce.create().verifier(),
                    "redirectUri",
                    REDIRECT_URI)),
            null);

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
  }

  private HttpResponse<String> iam(String method, String path, String body, String cookie)
      throws Exception {
    String port = service.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .method(
                method,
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

  private HttpResponse<String> me(String accessToken) throws Exception {
    String port = service.getEnvironment().getProperty("local.server.port");
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/iam/me"))
            .header("Authorization", "Bearer " + accessToken)
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode payload(String jwt) {
    return json.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[1]));
  }

  private static String sessionCookie(HttpResponse<String> response) {
    String header = response.headers().firstValue("Set-Cookie").orElseThrow();
    assertThat(header).startsWith("eventflow_sessao=");
    return header.substring("eventflow_sessao=".length()).split(";", 2)[0];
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
