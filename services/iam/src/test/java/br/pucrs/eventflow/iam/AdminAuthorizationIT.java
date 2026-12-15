package br.pucrs.eventflow.iam;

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
 * Scenarios of the autorizacao-rbac spec for the IAM: the administration routes ({@code
 * /api/iam/admin/**}) require {@code ADMIN}, over HTTP and with real signed tokens.
 *
 * <p>The routes of US-15 and US-17 may not exist on this branch: Spring Security decides before the
 * request is dispatched, so an authorized call to a missing route answers 404, never 401 or 403.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class AdminAuthorizationIT {

  private static final String ISSUER = "http://localhost:8180/realms/eventflow";
  private static final String ADMIN_ROUTE = "/api/iam/admin/organizadores";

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
        new SpringApplicationBuilder(IamApplication.class)
            .run(
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                "--KEYCLOAK_JWK_SET_URI=http://localhost:"
                    + jwksServer.getAddress().getPort()
                    + "/certs",
                // Not reached: no session starts in these tests.
                "--KEYCLOAK_URL=http://localhost:8180",
                "--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa",
                "--REDIS_HOST=localhost",
                "--REDIS_PORT=6379",
                "--REDIS_PASSWORD=unused");
  }

  @AfterAll
  static void stop() {
    service.close();
    jwksServer.stop(0);
  }

  @Test
  void withoutTokenIsUnauthorized() throws Exception {
    assertThat(get(ADMIN_ROUTE, null).statusCode()).isEqualTo(401);
  }

  @Test
  void clienteIsForbidden() throws Exception {
    assertThat(get(ADMIN_ROUTE, token(List.of("CLIENTE"))).statusCode()).isEqualTo(403);
  }

  @Test
  void organizadorAndOperadorAreNotAdmin() throws Exception {
    String token = token(List.of("CLIENTE", "ORGANIZADOR", "OPERADOR", "offline_access"));

    assertThat(get(ADMIN_ROUTE, token).statusCode()).isEqualTo(403);
    assertThat(get("/api/iam/admin/auditoria", token).statusCode()).isEqualTo(403);
  }

  @Test
  void tokenWithoutRolesIsForbidden() throws Exception {
    String token = sign(baseClaims().build(), realmKey);

    assertThat(get(ADMIN_ROUTE, token).statusCode()).isEqualTo(403);
  }

  @Test
  void adminPassesAuthorization() throws Exception {
    String token = token(List.of("CLIENTE", "ADMIN"));

    assertThat(get(ADMIN_ROUTE, token).statusCode()).isNotIn(401, 403);
    assertThat(get("/api/iam/admin/auditoria", token).statusCode()).isNotIn(401, 403);
  }

  @Test
  void otherRoutesAcceptAnyValidToken() throws Exception {
    assertThat(get("/api/iam/me", token(List.of("CLIENTE"))).statusCode()).isEqualTo(200);
  }

  @Test
  void rejectedAdminTokensAreUnauthorized() throws Exception {
    Instant past = Instant.now().minus(Duration.ofMinutes(10));
    String expired =
        sign(
            adminClaims()
                .issueTime(Date.from(past))
                .expirationTime(Date.from(past.plus(Duration.ofMinutes(5))))
                .build(),
            realmKey);
    // Same key id as the realm key, so only the signature tells them apart.
    RSAKey otherKey = new RSAKeyGenerator(2048).keyID("realm-key").generate();
    String otherSignature = sign(adminClaims().build(), otherKey);
    String otherIssuer =
        sign(adminClaims().issuer("http://localhost:8180/realms/outro").build(), realmKey);

    for (String token : List.of(expired, otherSignature, otherIssuer)) {
      assertThat(get(ADMIN_ROUTE, token).statusCode()).isEqualTo(401);
    }
  }

  @Test
  void healthNeedsNoToken() throws Exception {
    // Redis is not running here, so the health is DOWN (503): what matters is that it is not 401.
    assertThat(get("/actuator/health", null).statusCode()).isIn(200, 503);
  }

  private static JWTClaimsSet.Builder baseClaims() {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(UUID.randomUUID().toString())
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
        .claim("name", "Ana Souza")
        .claim("email", "ana@example.com");
  }

  private static JWTClaimsSet.Builder adminClaims() {
    return baseClaims().claim("realm_access", Map.of("roles", List.of("ADMIN")));
  }

  private static String token(List<String> roles) throws Exception {
    return sign(baseClaims().claim("realm_access", Map.of("roles", roles)).build(), realmKey);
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
}
