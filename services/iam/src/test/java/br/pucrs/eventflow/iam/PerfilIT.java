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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the perfil-usuario spec, over HTTP and with real signed tokens.
 *
 * <p>The test plays the role of Keycloak: it serves a JWKS with its own RSA key and signs the
 * tokens with it. Tokens signed by another key or issued by another issuer must be rejected.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class PerfilIT {

  private static final String ISSUER = "http://localhost:8180/realms/eventflow";

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  private static RSAKey realmKey;
  private static HttpServer jwksServer;
  private static ConfigurableApplicationContext service;
  private static JdbcClient jdbc;

  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();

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
                // Sessions are not used here; Redis and Keycloak are only reached when one starts.
                "--KEYCLOAK_URL=http://localhost:8180",
                "--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa",
                "--KEYCLOAK_CLIENT_ID=eventflow-iam",
                "--KEYCLOAK_CLIENT_SECRET=unused",
                "--REDIS_HOST=localhost",
                "--REDIS_PORT=6379",
                "--REDIS_PASSWORD=unused");
    jdbc = service.getBean(JdbcClient.class);
  }

  @AfterAll
  static void stop() {
    service.close();
    jwksServer.stop(0);
  }

  @BeforeEach
  void emptyTable() {
    jdbc.sql("DELETE FROM usuario").update();
  }

  @Test
  void clienteGetsTheProfileFromTheToken() throws Exception {
    UUID sub = UUID.randomUUID();

    HttpResponse<String> response = getMe(token(claims(sub, "Ana Souza")));

    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode body = json.readTree(response.body());
    assertThat(body.path("nome").asString()).isEqualTo("Ana Souza");
    assertThat(body.path("email").asString()).isEqualTo("ana@example.com");
    assertThat(body.path("estado").asString()).isEqualTo("ATIVO");
    assertThat(body.path("papeis").size()).isEqualTo(1);
    assertThat(body.path("papeis").get(0).asString()).isEqualTo("CLIENTE");
  }

  @Test
  void firstAccessCreatesASingleActiveProfile() throws Exception {
    UUID sub = UUID.randomUUID();

    JsonNode body = json.readTree(getMe(token(claims(sub, "Ana Souza"))).body());

    Map<String, Object> row =
        jdbc.sql("SELECT * FROM usuario WHERE keycloak_id = ?").param(sub).query().singleRow();
    assertThat(rows()).isEqualTo(1);
    assertThat(row.get("id").toString()).isEqualTo(body.path("id").asString());
    assertThat(row.get("nome")).isEqualTo("Ana Souza");
    assertThat(row.get("email")).isEqualTo("ana@example.com");
    assertThat(row.get("estado")).isEqualTo("ATIVO");
    assertThat(body.path("criadoEm").asString()).isNotBlank();
  }

  @Test
  void repeatedCallsKeepOneProfile() throws Exception {
    UUID sub = UUID.randomUUID();

    JsonNode first = json.readTree(getMe(token(claims(sub, "Ana Souza"))).body());
    JsonNode second = json.readTree(getMe(token(claims(sub, "Ana Souza"))).body());

    assertThat(rows()).isEqualTo(1);
    assertThat(second.path("id")).isEqualTo(first.path("id"));
    assertThat(second.path("criadoEm")).isEqualTo(first.path("criadoEm"));
  }

  @Test
  void nameChangedInTheProviderIsUpdated() throws Exception {
    UUID sub = UUID.randomUUID();
    JsonNode before = json.readTree(getMe(token(claims(sub, "Ana Souza"))).body());

    JsonNode after = json.readTree(getMe(token(claims(sub, "Ana Souza Lima"))).body());

    assertThat(after.path("nome").asString()).isEqualTo("Ana Souza Lima");
    assertThat(after.path("id")).isEqualTo(before.path("id"));
    assertThat(after.path("criadoEm")).isEqualTo(before.path("criadoEm"));
    assertThat(
            jdbc.sql("SELECT nome FROM usuario WHERE keycloak_id = ?")
                .param(sub)
                .query(String.class)
                .single())
        .isEqualTo("Ana Souza Lima");
  }

  @Test
  void requestWithoutTokenIsUnauthorized() throws Exception {
    HttpResponse<String> response = getMe(null);

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(rows()).isZero();
  }

  @Test
  void expiredTokenIsUnauthorized() throws Exception {
    Instant past = Instant.now().minus(Duration.ofMinutes(10));
    JWTClaimsSet expired =
        new JWTClaimsSet.Builder(claims(UUID.randomUUID(), "Ana Souza"))
            .issueTime(Date.from(past))
            .expirationTime(Date.from(past.plus(Duration.ofMinutes(5))))
            .build();

    HttpResponse<String> response = getMe(token(expired));

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(rows()).isZero();
  }

  @Test
  void tokenSignedByAnotherKeyIsUnauthorized() throws Exception {
    // Same key id as the realm key, so only the signature tells them apart.
    RSAKey otherKey = new RSAKeyGenerator(2048).keyID("realm-key").generate();

    HttpResponse<String> response = getMe(sign(claims(UUID.randomUUID(), "Ana Souza"), otherKey));

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(rows()).isZero();
  }

  @Test
  void tokenFromAnotherIssuerIsUnauthorized() throws Exception {
    JWTClaimsSet otherIssuer =
        new JWTClaimsSet.Builder(claims(UUID.randomUUID(), "Ana Souza"))
            .issuer("http://localhost:8180/realms/outro")
            .build();

    HttpResponse<String> response = getMe(token(otherIssuer));

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(rows()).isZero();
  }

  /** Claims of an access token issued by the eventflow realm to a newly registered cliente. */
  private static JWTClaimsSet claims(UUID sub, String name) {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(sub.toString())
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
        .claim("name", name)
        .claim("email", "ana@example.com")
        .claim(
            "realm_access",
            Map.of("roles", List.of("offline_access", "default-roles-eventflow", "CLIENTE")))
        .build();
  }

  private static String token(JWTClaimsSet claims) throws Exception {
    return sign(claims, realmKey);
  }

  private static String sign(JWTClaimsSet claims, RSAKey key) throws Exception {
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(key));
    return jwt.serialize();
  }

  private HttpResponse<String> getMe(String token) throws Exception {
    String port = service.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/iam/me"));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static int rows() {
    return jdbc.sql("SELECT count(*) FROM usuario").query(Integer.class).single();
  }
}
