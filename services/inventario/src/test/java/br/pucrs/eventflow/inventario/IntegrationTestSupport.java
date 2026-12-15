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
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base of the integration tests that exercise the whole service over HTTP: PostgreSQL and Kafka in
 * Testcontainers, a JWKS server playing the role of Keycloak (as in the PerfilIT of the IAM) and a
 * {@link MutableClock}. Everything starts once per test run and is shared by the subclasses; each
 * test creates its own event, so tests do not see each other's data.
 */
abstract class IntegrationTestSupport {

  static final String ISSUER = "http://localhost:8180/realms/eventflow";
  static final String TOPIC = "inventario.reservas";
  static final String PEDIDOS_TOPIC = "checkout.pedidos";

  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));
  static final MutableClock CLOCK = new MutableClock(Instant.now().truncatedTo(ChronoUnit.MICROS));

  static final RSAKey REALM_KEY;
  static final HttpServer JWKS;
  static final ConfigurableApplicationContext SERVICE;
  static final JdbcClient JDBC;

  static final HttpClient HTTP = HttpClient.newHttpClient();
  static final JsonMapper JSON = JsonMapper.builder().build();

  static {
    try {
      PG.start();
      KAFKA.start();
      createTopic();
      REALM_KEY = new RSAKeyGenerator(2048).keyID("realm-key").generate();
      JWKS = jwksServer(REALM_KEY);
      SERVICE = startService(CLOCK);
      JDBC = SERVICE.getBean(JdbcClient.class);
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  /**
   * Starts an instance of the service over the shared database and broker, with its own clock. Each
   * call is a new process as far as the service knows: nothing in memory is shared with SERVICE.
   */
  static ConfigurableApplicationContext startService(Clock clock) throws IOException {
    return new SpringApplicationBuilder(InventarioApplication.class)
        .initializers(context -> context.getBeanFactory().registerSingleton("clock", clock))
        .run(
            "--DB_URL=" + PG.getJdbcUrl(),
            "--DB_USER=" + PG.getUsername(),
            "--DB_PASSWORD=" + PG.getPassword(),
            "--PORT=0",
            "--KEYCLOAK_ISSUER_URI=" + ISSUER,
            "--KEYCLOAK_JWK_SET_URI=http://localhost:" + JWKS.getAddress().getPort() + "/certs",
            "--KAFKA_BOOTSTRAP_SERVERS=" + KAFKA.getBootstrapServers(),
            "--IMAGENS_DIR=" + Files.createTempDirectory("imagens"),
            // No Redis: the catalog cache (US-21) falls back to the database, as in ApiTestKit.
            "--REDIS_HOST=localhost",
            "--REDIS_PORT=1",
            "--outbox.relay.interval-ms=100",
            "--RESERVA_EXPIRATION_INTERVAL=100ms",
            // The consumer of order.paid (US-32) runs against the broker of the tests, with short
            // retries; it is off by default in the tests (src/test/resources).
            "--spring.kafka.listener.auto-startup=true",
            "--consumer.retry.initial-interval-ms=50",
            // The service waits at most 5 s for a connection, so that the health check does not
            // hang with the database down. Hundreds of requests released at once can queue longer
            // than that for the 10 connections of the pool; these tests check correctness under
            // concurrency, not capacity (that is the load test of US-49).
            "--spring.datasource.hikari.connection-timeout=30000");
  }

  // ---------------------------------------------------------------- HTTP

  static HttpResponse<String> post(String path, String body, UUID user) throws Exception {
    return send(
        request(path, user)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)));
  }

  static HttpResponse<String> get(String path, UUID user) throws Exception {
    return send(request(path, user).GET());
  }

  static HttpRequest.Builder request(String path, UUID user) throws Exception {
    String port = SERVICE.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (user != null) {
      request.header("Authorization", "Bearer " + token(user));
    }
    return request;
  }

  static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  static JsonNode json(HttpResponse<String> response) {
    return JSON.readTree(response.body());
  }

  /** Body of a reservation of seats and standing places. */
  static String reservaBody(UUID eventoId, List<UUID> assentos, Map<UUID, Integer> pista) {
    List<String> pistaItems = new ArrayList<>();
    pista.forEach(
        (setor, quantidade) ->
            pistaItems.add("{\"setorId\":\"%s\",\"quantidade\":%d}".formatted(setor, quantidade)));
    List<String> assentoItems = assentos.stream().map(id -> "\"" + id + "\"").toList();
    return "{\"eventoId\":\"%s\",\"assentoIds\":[%s],\"pista\":[%s]}"
        .formatted(eventoId, String.join(",", assentoItems), String.join(",", pistaItems));
  }

  /** Access token of the eventflow realm for a customer. */
  static String token(UUID sub) throws Exception {
    Instant now = Instant.now();
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .issuer(ISSUER)
            .subject(sub.toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
            .claim("realm_access", Map.of("roles", List.of("CLIENTE")))
            .build();
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(REALM_KEY.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(REALM_KEY));
    return jwt.serialize();
  }

  // ---------------------------------------------------------------- inventory fixtures

  /** A published event with sales open since yesterday. */
  static UUID eventoOnSale() {
    return evento("PUBLICADO", CLOCK.instant().minus(Duration.ofDays(1)));
  }

  static UUID evento(String estado, Instant aberturaVendas) {
    UUID id = UUID.randomUUID();
    JDBC.sql(
            """
            INSERT INTO evento (id, organizador_usuario_id, nome, descricao, categoria, data_hora,
                                local, cidade, abertura_vendas_em, estado, criado_em)
            VALUES (:id, :organizador, 'Festival de Verão', 'Festival', 'Música', :dataHora,
                    'Arena', 'Porto Alegre', :abertura, :estado, :criadoEm)
            """)
        .param("id", id)
        .param("organizador", UUID.randomUUID())
        .param("dataHora", CLOCK.instant().plus(Duration.ofDays(60)).atOffset(ZoneOffset.UTC))
        .param("abertura", aberturaVendas.atOffset(ZoneOffset.UTC))
        .param("estado", estado)
        .param("criadoEm", CLOCK.instant().minus(Duration.ofDays(2)).atOffset(ZoneOffset.UTC))
        .update();
    return id;
  }

  static UUID setor(UUID eventoId, String tipo, int capacidade) {
    UUID id = UUID.randomUUID();
    JDBC.sql(
            """
            INSERT INTO setor (id, evento_id, nome, tipo, capacidade, ordem)
            VALUES (:id, :eventoId, :nome, :tipo, :capacidade, 1)
            """)
        .param("id", id)
        .param("eventoId", eventoId)
        .param("nome", tipo + "-" + id)
        .param("tipo", tipo)
        .param("capacidade", capacidade)
        .update();
    return id;
  }

  /** {@code n} free seats in one row of the sector. */
  static List<UUID> assentos(UUID setorId, int n) {
    UUID fila = UUID.randomUUID();
    JDBC.sql("INSERT INTO fila (id, setor_id, rotulo, ordem) VALUES (:id, :setorId, 'A', 1)")
        .param("id", fila)
        .param("setorId", setorId)
        .update();
    List<UUID> ids = new ArrayList<>();
    for (int i = 1; i <= n; i++) {
      UUID id = UUID.randomUUID();
      JDBC.sql("INSERT INTO assento (id, fila_id, numero) VALUES (:id, :fila, :numero)")
          .param("id", id)
          .param("fila", fila)
          .param("numero", String.valueOf(i))
          .update();
      ids.add(id);
    }
    return ids;
  }

  /** A lot on sale until next month, started {@code 10 - ordem} days ago. */
  static UUID loteOnSale(UUID setorId, int ordem, String preco, int quantidade) {
    return lote(
        setorId,
        ordem,
        preco,
        quantidade,
        // Lots go on sale by start of sale (LoteVigente, US-20): a lower ordem starts earlier.
        CLOCK.instant().minus(Duration.ofDays(10L - ordem)),
        CLOCK.instant().plus(Duration.ofDays(30)));
  }

  static UUID lote(
      UUID setorId, int ordem, String preco, int quantidade, Instant inicio, Instant fim) {
    UUID id = UUID.randomUUID();
    JDBC.sql(
            """
            INSERT INTO lote (id, setor_id, nome, ordem, preco, quantidade, quantidade_disponivel,
                              inicio_venda, fim_venda)
            VALUES (:id, :setorId, :nome, :ordem, :preco, :quantidade, :quantidade, :inicio, :fim)
            """)
        .param("id", id)
        .param("setorId", setorId)
        .param("nome", "Lote " + ordem)
        .param("ordem", ordem)
        .param("preco", new BigDecimal(preco))
        .param("quantidade", quantidade)
        .param("inicio", inicio.atOffset(ZoneOffset.UTC))
        .param("fim", fim.atOffset(ZoneOffset.UTC))
        .update();
    return id;
  }

  static void setEstadoAssento(UUID assentoId, String estado) {
    JDBC.sql("UPDATE assento SET estado = :estado WHERE id = :id")
        .param("estado", estado)
        .param("criadoEm", CLOCK.instant().minus(Duration.ofDays(2)).atOffset(ZoneOffset.UTC))
        .param("id", assentoId)
        .update();
  }

  static String estadoAssento(UUID assentoId) {
    return JDBC.sql("SELECT estado FROM assento WHERE id = :id")
        .param("id", assentoId)
        .query(String.class)
        .single();
  }

  static int disponivel(UUID loteId) {
    return JDBC.sql("SELECT quantidade_disponivel FROM lote WHERE id = :id")
        .param("id", loteId)
        .query(Integer.class)
        .single();
  }

  static long reservasDoEvento(UUID eventoId) {
    return JDBC.sql("SELECT count(*) FROM reserva WHERE evento_id = :id")
        .param("id", eventoId)
        .query(Long.class)
        .single();
  }

  static long outboxDoEvento(UUID eventoId) {
    return JDBC.sql("SELECT count(*) FROM outbox WHERE payload ->> 'eventoId' = :id")
        .param("id", eventoId.toString())
        .query(Long.class)
        .single();
  }

  /** Waits up to 30 seconds for the condition. */
  static void await(String what, BooleanSupplier condition) throws InterruptedException {
    Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
    while (!condition.getAsBoolean()) {
      if (Instant.now().isAfter(deadline)) {
        throw new AssertionError("timed out waiting for " + what);
      }
      Thread.sleep(100);
    }
  }

  static String estadoReserva(UUID reservaId) {
    return JDBC.sql("SELECT estado FROM reserva WHERE id = :id")
        .param("id", reservaId)
        .query(String.class)
        .single();
  }

  static long outboxRows(UUID reservaId, String tipoEvento) {
    return JDBC.sql(
            "SELECT count(*) FROM outbox WHERE agregado_id = :id AND tipo_evento = :tipoEvento")
        .param("id", reservaId)
        .param("tipoEvento", tipoEvento)
        .query(Long.class)
        .single();
  }

  /** Reads the topic from the beginning until the message with this key and event type arrives. */
  static ConsumerRecord<String, String> readMessage(String key, String eventType) {
    Properties config = new Properties();
    config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
    config.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
    config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
      consumer.subscribe(List.of(TOPIC));
      Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
      List<String> seen = new ArrayList<>();
      while (Instant.now().isBefore(deadline)) {
        for (ConsumerRecord<String, String> message : consumer.poll(Duration.ofMillis(500))) {
          if (key.equals(message.key())
              && eventType.equals(JSON.readTree(message.value()).path("eventType").asString())) {
            return message;
          }
          seen.add(message.key());
        }
      }
      throw new AssertionError(
          "no " + eventType + " with key " + key + " in " + TOPIC + "; saw " + seen);
    }
  }

  // ---------------------------------------------------------------- setup

  private static void createTopic() throws Exception {
    try (Admin admin =
        Admin.create(
            Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
      admin
          .createTopics(
              List.of(
                  new NewTopic(TOPIC, 6, (short) 1),
                  new NewTopic(PEDIDOS_TOPIC, 6, (short) 1),
                  new NewTopic(PEDIDOS_TOPIC + ".DLT", 6, (short) 1)))
          .all()
          .get();
    }
  }

  private static HttpServer jwksServer(RSAKey key) throws Exception {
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
    return server;
  }
}
