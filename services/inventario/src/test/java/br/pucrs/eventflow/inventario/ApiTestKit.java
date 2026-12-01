package br.pucrs.eventflow.inventario;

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
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the HTTP integration tests share: a service started against real PostgreSQL and Kafka, a
 * JWKS server playing Keycloak, signed tokens and small HTTP helpers.
 */
final class ApiTestKit implements AutoCloseable {

  static final String ISSUER = "http://localhost:8180/realms/eventflow";

  final JsonMapper json = JsonMapper.builder().build();
  final ConfigurableApplicationContext service;
  final JdbcClient jdbc;
  final String base;

  private final RSAKey realmKey;
  private final HttpServer jwksServer;
  private final KafkaContainer kafka;
  private final HttpClient http = HttpClient.newHttpClient();

  private ApiTestKit(
      RSAKey realmKey,
      HttpServer jwksServer,
      KafkaContainer kafka,
      ConfigurableApplicationContext service) {
    this.realmKey = realmKey;
    this.jwksServer = jwksServer;
    this.kafka = kafka;
    this.service = service;
    this.jdbc = service.getBean(JdbcClient.class);
    this.base =
        "http://localhost:"
            + service.getEnvironment().getProperty("local.server.port")
            + "/api/inventario";
  }

  static ApiTestKit start(
      PostgreSQLContainer pg, KafkaContainer kafka, Class<?> testConfiguration, String... extra)
      throws Exception {
    return start(pg, kafka, null, testConfiguration, extra);
  }

  /** Starts the service; without a Redis container the cache points at a closed port. */
  static ApiTestKit start(
      PostgreSQLContainer pg,
      KafkaContainer kafka,
      org.testcontainers.containers.GenericContainer<?> redis,
      Class<?> testConfiguration,
      String... extra)
      throws Exception {
    RSAKey key = new RSAKeyGenerator(2048).keyID("realm-key").generate();
    byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/certs",
        exchange -> {
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, jwks.length);
          exchange.getResponseBody().write(jwks);
          exchange.close();
        });
    server.start();
    List<String> args =
        new ArrayList<>(
            List.of(
                "--DB_URL=" + pg.getJdbcUrl(),
                "--DB_USER=" + pg.getUsername(),
                "--DB_PASSWORD=" + pg.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                "--KEYCLOAK_JWK_SET_URI=http://localhost:"
                    + server.getAddress().getPort()
                    + "/certs",
                "--KAFKA_BOOTSTRAP_SERVERS=" + kafka.getBootstrapServers(),
                "--IMAGENS_DIR=" + Files.createTempDirectory("inventario-imagens"),
                "--REDIS_HOST=" + (redis == null ? "localhost" : redis.getHost()),
                "--REDIS_PORT=" + (redis == null ? 1 : redis.getMappedPort(6379)),
                "--outbox.relay.interval-ms=200"));
    args.addAll(List.of(extra));
    SpringApplicationBuilder builder =
        testConfiguration == null
            ? new SpringApplicationBuilder(InventarioApplication.class)
            : new SpringApplicationBuilder(InventarioApplication.class, testConfiguration);
    return new ApiTestKit(key, server, kafka, builder.run(args.toArray(String[]::new)));
  }

  @Override
  public void close() {
    service.close();
    jwksServer.stop(0);
  }

  // ---- tokens ----------------------------------------------------------------------------------

  String token(UUID sub, String... roles) throws Exception {
    return sign(claims(sub, List.of(roles)), realmKey);
  }

  String sign(JWTClaimsSet claims, RSAKey key) throws Exception {
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(key));
    return jwt.serialize();
  }

  static JWTClaimsSet claims(UUID sub, List<String> roles) {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(sub.toString())
        .claim("realm_access", Map.of("roles", roles))
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
        .build();
  }

  // ---- http ------------------------------------------------------------------------------------

  HttpResponse<String> get(String path, String token) throws Exception {
    return send(request(path, token).GET().build());
  }

  HttpResponse<String> post(String path, String token, String body) throws Exception {
    return send(
        request(path, token)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(body))
            .build());
  }

  HttpResponse<String> put(String path, String token, String body) throws Exception {
    return send(
        request(path, token)
            .header("Content-Type", "application/json")
            .PUT(BodyPublishers.ofString(body))
            .build());
  }

  HttpResponse<String> delete(String path, String token) throws Exception {
    return send(request(path, token).DELETE().build());
  }

  JsonNode body(HttpResponse<String> response) {
    return json.readTree(response.body());
  }

  private HttpRequest.Builder request(String path, String token) {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
    if (token != null) {
      b.header("Authorization", "Bearer " + token);
    }
    return b;
  }

  private HttpResponse<String> send(HttpRequest request) throws Exception {
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  // ---- kafka -----------------------------------------------------------------------------------

  /** Waits (up to 30 s) for a message of the topic with the given key. */
  ConsumerRecord<String, String> awaitMessage(String topic, String key) {
    try (KafkaConsumer<String, String> consumer =
        new KafkaConsumer<>(
            Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer())) {
      consumer.subscribe(List.of(topic));
      long deadline = System.currentTimeMillis() + 30_000;
      while (System.currentTimeMillis() < deadline) {
        for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
          if (key.equals(record.key())) {
            return record;
          }
        }
      }
    }
    throw new AssertionError("No message with key " + key + " on " + topic);
  }
}
