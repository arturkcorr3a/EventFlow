package br.pucrs.eventflow.iam;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.iam.domain.TokenSessao;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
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
 * Scenarios of the autenticacao spec for the session (US-13), over HTTP, with real PostgreSQL and
 * Redis (US-13.5).
 *
 * <p>The test plays the role of Keycloak: it serves the token, logout and JWKS endpoints of the
 * realm, signs the access tokens with its own key and keeps the refresh tokens it considers valid.
 * The end-to-end flow against a real Keycloak is in SessaoKeycloakIT.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class SessaoIT {

  private static final String ISSUER = "http://localhost:8180/realms/eventflow";
  private static final String REALM_PATH = "/realms/eventflow/protocol/openid-connect";
  private static final String REDIS_PASSWORD = "redis-test";
  private static final String CODE = "valid-code";
  private static final String VERIFIER = "valid-verifier";
  private static final String REDIRECT_URI = "http://localhost:5173/auth/callback";
  private static final String SUB = UUID.randomUUID().toString();

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:8.10-alpine"))
          .withCommand("redis-server", "--requirepass", REDIS_PASSWORD)
          .withExposedPorts(6379);

  private static FakeKeycloak keycloak;
  private static ConfigurableApplicationContext service;
  private static StringRedisTemplate redis;

  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();

  @BeforeAll
  static void start() throws Exception {
    keycloak = new FakeKeycloak();
    service =
        new SpringApplicationBuilder(IamApplication.class)
            .run(
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                "--KEYCLOAK_JWK_SET_URI=" + keycloak.url() + REALM_PATH + "/certs",
                "--KEYCLOAK_URL=" + keycloak.url(),
                "--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa",
                "--KEYCLOAK_CLIENT_ID=eventflow-iam",
                "--KEYCLOAK_CLIENT_SECRET=unused",
                "--REDIS_HOST=" + REDIS.getHost(),
                "--REDIS_PORT=" + REDIS.getMappedPort(6379),
                "--REDIS_PASSWORD=" + REDIS_PASSWORD);
    redis = service.getBean(StringRedisTemplate.class);
  }

  @AfterAll
  static void stop() {
    service.close();
    keycloak.stop();
  }

  @BeforeEach
  void reset() {
    keycloak.reset();
    redis.delete(redis.keys("iam:refresh:*"));
  }

  @Test
  void validCodeStartsASessionStoredUnderTheHashOfTheCookie() throws Exception {
    HttpResponse<String> response = startSession(CODE, VERIFIER);

    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode body = json.readTree(response.body());
    assertThat(body.path("accessToken").asString()).isNotBlank();
    assertThat(body.path("expiresIn").asLong()).isEqualTo(300);
    assertThat(response.body()).doesNotContain("kc-refresh");
    String cookie = sessionCookie(response).orElseThrow();
    assertThat(setCookie(response))
        .contains("HttpOnly")
        .contains("SameSite=Strict")
        .contains("Path=/api/iam/sessao");

    String key = "iam:refresh:" + new TokenSessao(cookie).hash();
    assertThat(redis.keys("iam:refresh:*")).containsExactly(key);
    assertThat(redis.getExpire(key)).isPositive().isLessThanOrEqualTo(1800);
    assertThat(redis.keys("*" + cookie + "*")).isEmpty();
    assertThat(redis.opsForValue().get(key)).doesNotContain(cookie);
  }

  @Test
  void invalidCodeOrWrongVerifierIsUnauthorizedWithoutSession() throws Exception {
    HttpResponse<String> usedCode = startSession("used-code", VERIFIER);
    HttpResponse<String> wrongVerifier = startSession(CODE, "other-verifier");

    assertThat(usedCode.statusCode()).isEqualTo(401);
    assertThat(wrongVerifier.statusCode()).isEqualTo(401);
    assertThat(sessionCookie(usedCode)).isEmpty();
    assertThat(sessionCookie(wrongVerifier)).isEmpty();
    assertThat(redis.keys("iam:refresh:*")).isEmpty();
  }

  @Test
  void incompleteRequestIsBadRequestWithoutCallingKeycloak() throws Exception {
    HttpResponse<String> response = post("/api/iam/sessao", "{\"code\":\"" + CODE + "\"}", null);

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(keycloak.tokenRequests.get()).isZero();
  }

  @Test
  void renewalRotatesTheCookieAndTheKey() throws Exception {
    String first = sessionCookie(startSession(CODE, VERIFIER)).orElseThrow();

    HttpResponse<String> renewed = renew(first);

    assertThat(renewed.statusCode()).isEqualTo(200);
    assertThat(json.readTree(renewed.body()).path("accessToken").asString()).isNotBlank();
    String second = sessionCookie(renewed).orElseThrow();
    assertThat(second).isNotEqualTo(first);
    assertThat(redis.hasKey("iam:refresh:" + new TokenSessao(first).hash())).isFalse();
    assertThat(redis.hasKey("iam:refresh:" + new TokenSessao(second).hash())).isTrue();
  }

  @Test
  void previousCookieValueIsRejected() throws Exception {
    String first = sessionCookie(startSession(CODE, VERIFIER)).orElseThrow();
    renew(first);

    HttpResponse<String> reused = renew(first);

    assertThat(reused.statusCode()).isEqualTo(401);
    assertThat(setCookie(reused)).contains("Max-Age=0");
  }

  @Test
  void renewalWithoutCookieIsUnauthorized() throws Exception {
    assertThat(renew(null).statusCode()).isEqualTo(401);
  }

  @Test
  void sessionEndedInKeycloakIsUnauthorizedAndDropped() throws Exception {
    String cookie = sessionCookie(startSession(CODE, VERIFIER)).orElseThrow();
    keycloak.validRefreshTokens.clear();

    HttpResponse<String> response = renew(cookie);

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(setCookie(response)).contains("Max-Age=0");
    assertThat(redis.keys("iam:refresh:*")).isEmpty();
  }

  @Test
  void keycloakDownIsUnavailableAndTheSessionSurvives() throws Exception {
    String cookie = sessionCookie(startSession(CODE, VERIFIER)).orElseThrow();
    keycloak.down = true;

    HttpResponse<String> whileDown = renew(cookie);
    keycloak.down = false;
    HttpResponse<String> afterwards = renew(cookie);

    assertThat(whileDown.statusCode()).isEqualTo(503);
    assertThat(afterwards.statusCode()).isEqualTo(200);
  }

  @Test
  void renewalAfterLogoutIsUnauthorized() throws Exception {
    String cookie = sessionCookie(startSession(CODE, VERIFIER)).orElseThrow();
    String refreshToken = keycloak.validRefreshTokens.iterator().next();

    HttpResponse<String> logout = logout(cookie);

    assertThat(logout.statusCode()).isEqualTo(204);
    assertThat(setCookie(logout)).contains("Max-Age=0");
    assertThat(redis.keys("iam:refresh:*")).isEmpty();
    assertThat(keycloak.loggedOut).containsExactly(refreshToken);
    assertThat(renew(cookie).statusCode()).isEqualTo(401);
  }

  @Test
  void repeatedLogoutIsNoContent() throws Exception {
    String cookie = sessionCookie(startSession(CODE, VERIFIER)).orElseThrow();
    logout(cookie);

    assertThat(logout(cookie).statusCode()).isEqualTo(204);
    assertThat(logout(null).statusCode()).isEqualTo(204);
    assertThat(keycloak.loggedOut).hasSize(1);
  }

  @Test
  void expiredSessionIsUnauthorized() throws Exception {
    keycloak.refreshExpiresIn = 1;
    String cookie = sessionCookie(startSession(CODE, VERIFIER)).orElseThrow();

    Thread.sleep(1500);

    assertThat(redis.keys("iam:refresh:*")).isEmpty();
    assertThat(renew(cookie).statusCode()).isEqualTo(401);
  }

  private HttpResponse<String> startSession(String code, String verifier) throws Exception {
    String body =
        json.writeValueAsString(
            Map.of("code", code, "codeVerifier", verifier, "redirectUri", REDIRECT_URI));
    return post("/api/iam/sessao", body, null);
  }

  private HttpResponse<String> renew(String cookie) throws Exception {
    return post("/api/iam/sessao/renovacao", null, cookie);
  }

  private HttpResponse<String> logout(String cookie) throws Exception {
    return send("DELETE", "/api/iam/sessao", null, cookie);
  }

  private HttpResponse<String> post(String path, String body, String cookie) throws Exception {
    return send("POST", path, body, cookie);
  }

  private HttpResponse<String> send(String method, String path, String body, String cookie)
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

  private static String setCookie(HttpResponse<String> response) {
    return response.headers().firstValue("Set-Cookie").orElse("");
  }

  /** Value of the session cookie set by the response, if it sets a non-empty one. */
  private static Optional<String> sessionCookie(HttpResponse<String> response) {
    String header = setCookie(response);
    if (!header.startsWith("eventflow_sessao=")) {
      return Optional.empty();
    }
    String value = header.substring("eventflow_sessao=".length()).split(";", 2)[0];
    return value.isEmpty() ? Optional.empty() : Optional.of(value);
  }

  /** Token, logout and JWKS endpoints of the eventflow realm, with state the tests can change. */
  static final class FakeKeycloak {

    final Set<String> validRefreshTokens = ConcurrentHashMap.newKeySet();
    final Set<String> loggedOut = ConcurrentHashMap.newKeySet();
    final AtomicInteger tokenRequests = new AtomicInteger();
    volatile boolean down;
    volatile long refreshExpiresIn;

    private final RSAKey key;
    private final HttpServer server;
    private final AtomicInteger issued = new AtomicInteger();

    FakeKeycloak() throws Exception {
      key = new RSAKeyGenerator(2048).keyID("realm-key").generate();
      byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
      server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
      server.createContext(REALM_PATH + "/certs", exchange -> respond(exchange, 200, jwks));
      server.createContext(REALM_PATH + "/token", this::token);
      server.createContext(REALM_PATH + "/logout", this::logout);
      server.start();
      reset();
    }

    String url() {
      return "http://localhost:" + server.getAddress().getPort();
    }

    void reset() {
      validRefreshTokens.clear();
      loggedOut.clear();
      tokenRequests.set(0);
      down = false;
      refreshExpiresIn = 1800;
    }

    void stop() {
      server.stop(0);
    }

    private void token(HttpExchange exchange) throws IOException {
      tokenRequests.incrementAndGet();
      Map<String, String> form = form(exchange);
      if (down) {
        respond(exchange, 503, new byte[0]);
        return;
      }
      boolean granted =
          switch (form.get("grant_type")) {
            case "authorization_code" ->
                CODE.equals(form.get("code"))
                    && VERIFIER.equals(form.get("code_verifier"))
                    && REDIRECT_URI.equals(form.get("redirect_uri"))
                    && "eventflow-spa".equals(form.get("client_id"));
            case "refresh_token" -> validRefreshTokens.contains(form.get("refresh_token"));
            default -> false;
          };
      if (!granted) {
        respond(exchange, 400, "{\"error\":\"invalid_grant\"}".getBytes(StandardCharsets.UTF_8));
        return;
      }
      String refreshToken = "kc-refresh-" + issued.incrementAndGet();
      validRefreshTokens.add(refreshToken);
      String body =
          """
          {"access_token":"%s","expires_in":300,"refresh_token":"%s",
           "refresh_expires_in":%d,"token_type":"Bearer"}
          """
              .formatted(accessToken(), refreshToken, refreshExpiresIn);
      respond(exchange, 200, body.getBytes(StandardCharsets.UTF_8));
    }

    private void logout(HttpExchange exchange) throws IOException {
      String refreshToken = form(exchange).get("refresh_token");
      if (!validRefreshTokens.remove(refreshToken)) {
        respond(exchange, 400, "{\"error\":\"invalid_grant\"}".getBytes(StandardCharsets.UTF_8));
        return;
      }
      loggedOut.add(refreshToken);
      respond(exchange, 204, new byte[0]);
    }

    private String accessToken() {
      Instant now = Instant.now();
      JWTClaimsSet claims =
          new JWTClaimsSet.Builder()
              .issuer(ISSUER)
              .subject(SUB)
              .issueTime(Date.from(now))
              .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
              .claim("name", "Ana Souza")
              .claim("email", "ana@example.com")
              .build();
      try {
        SignedJWT jwt =
            new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
      } catch (Exception e) {
        throw new IllegalStateException(e);
      }
    }

    private static Map<String, String> form(HttpExchange exchange) throws IOException {
      String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      return Arrays.stream(raw.split("&"))
          .map(pair -> pair.split("=", 2))
          .filter(pair -> pair.length == 2)
          .collect(
              Collectors.toMap(
                  pair -> URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                  pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
      if (body.length > 0) {
        exchange.getResponseBody().write(body);
      }
      exchange.close();
    }
  }
}
