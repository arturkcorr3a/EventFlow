package br.pucrs.eventflow.telemetria;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Scenarios of the autorizacao-rbac spec for this service, over HTTP and with real signed tokens.
 *
 * <p>The test plays the role of Keycloak: it serves a JWKS with its own RSA key and signs the
 * tokens with it. The service has no routes yet, but Spring Security decides before the request is
 * dispatched: an authorized call answers 404, never 401 or 403.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class AuthorizationIT {

  private static final String ISSUER = "http://localhost:8180/realms/eventflow";
  private static final String ADMIN = "/api/telemetria/admin/recurso";
  private static final String ORGANIZADOR = "/api/telemetria/organizador/recurso";
  private static final String OPERADOR = "/api/telemetria/operador/recurso";
  private static final String OTHER = "/api/telemetria/recurso";

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  private static RSAKey realmKey;
  private static HttpServer jwksServer;
  private static ConfigurableApplicationContext service;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeAll
  static void start() throws Exception {
    realmKey = new RSAKeyGenerator(2048).keyID("realm-key").generate();
    byte[] jwks = new JWKSet(realmKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    jwksServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    jwksServer.createContext(
        "/certs",
        exchange -> {
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, jwks.length);
          exchange.getResponseBody().write(jwks);
          exchange.close();
        });
    jwksServer.start();

    service =
        new SpringApplicationBuilder(TelemetriaApplication.class)
            .run(
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                "--KEYCLOAK_JWK_SET_URI=http://localhost:"
                    + jwksServer.getAddress().getPort()
                    + "/certs",
                "--KAFKA_BOOTSTRAP_SERVERS=localhost:1",
                "--spring.kafka.listener.auto-startup=false");
  }

  @AfterAll
  static void stop() {
    service.close();
    jwksServer.stop(0);
  }

  @Test
  void withoutTokenIsUnauthorized() throws Exception {
    for (String path : List.of(ADMIN, ORGANIZADOR, OPERADOR, OTHER)) {
      assertThat(get(path, null).statusCode()).as(path).isEqualTo(401);
    }
  }

  @Test
  void rejectedTokensAreUnauthorized() throws Exception {
    Instant past = Instant.now().minus(Duration.ofMinutes(10));
    String expired =
        sign(
            claims(List.of("CLIENTE"))
                .issueTime(Date.from(past))
                .expirationTime(Date.from(past.plus(Duration.ofMinutes(5))))
                .build(),
            realmKey);
    // Same key id as the realm key, so only the signature tells them apart.
    RSAKey otherKey = new RSAKeyGenerator(2048).keyID("realm-key").generate();
    String otherSignature = sign(claims(List.of("CLIENTE")).build(), otherKey);
    String otherIssuer =
        sign(
            claims(List.of("CLIENTE")).issuer("http://localhost:8180/realms/outro").build(),
            realmKey);

    for (String token : List.of(expired, otherSignature, otherIssuer)) {
      assertThat(get(OTHER, token).statusCode()).isEqualTo(401);
    }
  }

  @Test
  void tokenWithoutRolesIsForbiddenOnRoleRoutes() throws Exception {
    String token = sign(baseClaims().build(), realmKey);

    for (String path : List.of(ADMIN, ORGANIZADOR, OPERADOR)) {
      assertThat(get(path, token).statusCode()).as(path).isEqualTo(403);
    }
  }

  @Test
  void adminRoutesRequireAdmin() throws Exception {
    assertThat(status(ADMIN, "CLIENTE")).isEqualTo(403);
    assertThat(status(ADMIN, "CLIENTE", "ORGANIZADOR", "OPERADOR", "offline_access"))
        .isEqualTo(403);
    assertThat(status(ADMIN, "ADMIN")).isNotIn(401, 403);
  }

  @Test
  void organizadorRoutesRequireOrganizador() throws Exception {
    assertThat(status(ORGANIZADOR, "CLIENTE")).isEqualTo(403);
    assertThat(status(ORGANIZADOR, "ADMIN", "OPERADOR")).isEqualTo(403);
    assertThat(status(ORGANIZADOR, "ORGANIZADOR")).isNotIn(401, 403);
  }

  @Test
  void operadorRoutesRequireOperadorAndAdminDoesNotStandIn() throws Exception {
    assertThat(status(OPERADOR, "CLIENTE")).isEqualTo(403);
    assertThat(status(OPERADOR, "ADMIN", "ORGANIZADOR")).isEqualTo(403);
    assertThat(status(OPERADOR, "OPERADOR")).isNotIn(401, 403);
  }

  @Test
  void otherRoutesAcceptAnyValidToken() throws Exception {
    assertThat(status(OTHER, "CLIENTE")).isNotIn(401, 403);
  }

  @Test
  void healthNeedsNoToken() throws Exception {
    assertThat(get("/actuator/health", null).statusCode()).isEqualTo(200);
  }

  @Test
  void navigationCollectionIsPublicAndRejectsInvalidToken() throws Exception {
    String body =
        """
        {"sessaoId":"sess-auth-it","eventos":[{"eventoId":"%s","tipo":"VISUALIZACAO_EVENTO"}]}
        """
            .formatted(UUID.randomUUID());

    assertThat(post("/api/telemetria/navegacao", body, null).statusCode()).isEqualTo(202);
    String validToken = sign(claims(List.of("CLIENTE")).build(), realmKey);
    assertThat(post("/api/telemetria/navegacao", body, validToken).statusCode()).isEqualTo(202);
    RSAKey otherKey = new RSAKeyGenerator(2048).keyID("realm-key").generate();
    String badToken = sign(claims(List.of("CLIENTE")).build(), otherKey);
    assertThat(post("/api/telemetria/navegacao", body, badToken).statusCode()).isEqualTo(401);
  }

  private int status(String path, String... roles) throws Exception {
    return get(path, sign(claims(List.of(roles)).build(), realmKey)).statusCode();
  }

  private static JWTClaimsSet.Builder baseClaims() {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(UUID.randomUUID().toString())
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))));
  }

  private static JWTClaimsSet.Builder claims(List<String> roles) {
    return baseClaims().claim("realm_access", Map.of("roles", roles));
  }

  private static String sign(JWTClaimsSet claims, RSAKey key) throws Exception {
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(key));
    return jwt.serialize();
  }

  private HttpResponse<String> get(String path, String token) throws Exception {
    String port = service.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String path, String body, String token) throws Exception {
    String port = service.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }
}
