package br.pucrs.eventflow.checkout;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.checkout.application.EventoProcessadoRepository;
import br.pucrs.eventflow.checkout.application.PedidoService;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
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
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checkout scenarios of the consistencia-pedido spec and the cancellation of pedido-estados (US-32)
 * with a real PostgreSQL and a real Kafka. The test plays Keycloak, the Inventário over HTTP (for
 * the creation of the orders) and the Inventário as producer of {@code inventario.reservas}. Every
 * order is created over HTTP with an {@code Idempotency-Key}, which US-28 makes mandatory.
 */
@ExtendWith(OutputCaptureExtension.class)
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class ConsistenciaPedidoIT {

  static final String ISSUER = "http://localhost:8180/realms/eventflow";
  static final String PEDIDOS = "/api/checkout/pedidos";
  static final String TOPIC = "inventario.reservas";
  static final String DLT = TOPIC + ".DLT";

  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));
  static final MutableClock CLOCK = new MutableClock(Instant.now().truncatedTo(ChronoUnit.MICROS));
  static final Map<String, String> INVENTARIO_ROUTES = new ConcurrentHashMap<>();

  static final RSAKey REALM_KEY;
  static final HttpServer JWKS;
  static final HttpServer INVENTARIO;
  static final KafkaProducer<String, String> PRODUCER;
  static final ConfigurableApplicationContext SERVICE;
  static final JdbcClient JDBC;
  static final PedidoService PEDIDO_SERVICE;

  static final HttpClient HTTP = HttpClient.newHttpClient();
  static final JsonMapper JSON = JsonMapper.builder().build();

  static {
    try {
      PG.start();
      KAFKA.start();
      try (Admin admin =
          Admin.create(
              Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
        admin
            .createTopics(
                List.of(new NewTopic(TOPIC, 6, (short) 1), new NewTopic(DLT, 6, (short) 1)))
            .all()
            .get(30, TimeUnit.SECONDS);
      }
      REALM_KEY = new RSAKeyGenerator(2048).keyID("realm-key").generate();
      JWKS = jwksServer(REALM_KEY);
      INVENTARIO = inventarioServer();
      PRODUCER =
          new KafkaProducer<>(
              Map.of(
                  ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                  ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName(),
                  ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName()));
      SERVICE = start(PG.getJdbcUrl(), "checkout", false);
      JDBC = SERVICE.getBean(JdbcClient.class);
      PEDIDO_SERVICE = SERVICE.getBean(PedidoService.class);
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  @AfterAll
  static void stop() {
    SERVICE.close();
    PRODUCER.close();
    JWKS.stop(0);
    INVENTARIO.stop(0);
    KAFKA.stop();
    PG.stop();
  }

  // ---------------------------------------------------------------- expiration and cancellation

  @Test
  void expiredReservationExpiresTheReservedOrder() throws Exception {
    Pedido pedido = criar(SERVICE);

    String eventId = send(0, pedido.reservaId(), "reservation.expired");

    awaitProcessed(eventId);
    assertThat(estado(pedido.id())).isEqualTo("EXPIRADO");
    assertThat(historico(pedido.id()).getLast())
        .isEqualTo(new Linha("RESERVADO", "EXPIRADO", true, "RESERVA_EXPIRADA"));
    JsonNode ultima = outbox(pedido.id()).getLast();
    assertThat(ultima.path("tipo").asString()).isEqualTo("order.status-changed");
    assertThat(ultima.path("payload").path("estadoDestino").asString()).isEqualTo("EXPIRADO");
    assertThat(ultima.path("payload").path("motivo").asString()).isEqualTo("RESERVA_EXPIRADA");
  }

  @Test
  void expiredReservationExpiresTheOrderAwaitingPayment() throws Exception {
    Pedido pedido = criar(SERVICE);
    transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_INICIADO);

    awaitProcessed(send(1, pedido.reservaId(), "reservation.expired"));

    assertThat(estado(pedido.id())).isEqualTo("EXPIRADO");
    assertThat(historico(pedido.id()).getLast())
        .isEqualTo(new Linha("AGUARDANDO", "EXPIRADO", true, "RESERVA_EXPIRADA"));
  }

  @Test
  void cancelledReservationExpiresTheOrderWithItsOwnReason() throws Exception {
    Pedido pedido = criar(SERVICE);

    awaitProcessed(send(2, pedido.reservaId(), "reservation.cancelled"));

    assertThat(estado(pedido.id())).isEqualTo("EXPIRADO");
    assertThat(historico(pedido.id()).getLast())
        .isEqualTo(new Linha("RESERVADO", "EXPIRADO", true, "RESERVA_CANCELADA"));
    JsonNode ultima = outbox(pedido.id()).getLast();
    assertThat(ultima.path("tipo").asString()).isEqualTo("order.status-changed");
    assertThat(ultima.path("payload").path("estadoDestino").asString()).isEqualTo("EXPIRADO");
    assertThat(ultima.path("payload").path("motivo").asString()).isEqualTo("RESERVA_CANCELADA");
  }

  @Test
  void reservationWithoutOrderIsRecordedAndConsumptionGoesOn() throws Exception {
    UUID semPedido = UUID.randomUUID();
    Pedido pedido = criar(SERVICE);

    String eventId = send(3, semPedido, "reservation.expired");
    String seguinte = send(3, pedido.reservaId(), "reservation.expired");

    awaitProcessed(seguinte);
    assertThat(processados(eventId)).isEqualTo(1);
    assertThat(estado(pedido.id())).isEqualTo("EXPIRADO");
    assertThat(
            JDBC.sql("SELECT count(*) FROM pedido WHERE reserva_id = :id")
                .param("id", semPedido)
                .query(Long.class)
                .single())
        .isZero();
  }

  @Test
  void createdReservationIsIgnored() throws Exception {
    Pedido pedido = criar(SERVICE);
    Pedido sentinela = criar(SERVICE);

    String created = send(4, pedido.reservaId(), "reservation.created");
    awaitProcessed(send(4, sentinela.reservaId(), "reservation.expired"));

    assertThat(processados(created)).isZero();
    assertThat(estado(pedido.id())).isEqualTo("RESERVADO");
    assertThat(historico(pedido.id())).hasSize(1);
  }

  // ---------------------------------------------------------------- idempotency

  @Test
  void sameMessageTwiceHasASingleEffect() throws Exception {
    Pedido pedido = criar(SERVICE);
    Pedido sentinela = criar(SERVICE);
    String eventId = UUID.randomUUID().toString();
    String message = message(eventId, "reservation.expired", pedido.reservaId());

    sendRaw(5, pedido.reservaId(), message);
    sendRaw(5, pedido.reservaId(), message);
    awaitProcessed(send(5, sentinela.reservaId(), "reservation.expired"));

    assertThat(processados(eventId)).isEqualTo(1);
    assertThat(historico(pedido.id()))
        .filteredOn(linha -> "RESERVA_EXPIRADA".equals(linha.motivo()))
        .hasSize(1);
    assertThat(outbox(pedido.id()))
        .filteredOn(m -> "RESERVA_EXPIRADA".equals(m.path("payload").path("motivo").asString()))
        .hasSize(1);
  }

  // ---------------------------------------------------------------- race with the payment

  @Test
  void approvalAfterTheConsumedExpirationIsRejectedAndRecorded(CapturedOutput output)
      throws Exception {
    Pedido pedido = criar(SERVICE);
    transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_INICIADO);
    awaitProcessed(send(0, pedido.reservaId(), "reservation.expired"));
    final int mensagens = outbox(pedido.id()).size();

    TransicaoPedido transicao = transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_APROVADO);

    assertThat(transicao.aceita()).isFalse();
    assertThat(estado(pedido.id())).isEqualTo("EXPIRADO");
    assertThat(historico(pedido.id()).getLast())
        .isEqualTo(new Linha("EXPIRADO", "PAGO", false, "PAGAMENTO_APROVADO"));
    assertThat(outbox(pedido.id())).hasSize(mensagens);
    assertThat(output.getOut())
        .contains("Rejected transition of order " + pedido.id() + " from EXPIRADO to PAGO");
  }

  @Test
  void expirationAfterThePaymentIsRejectedAndRecorded() throws Exception {
    Pedido pedido = criar(SERVICE);
    transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_INICIADO);
    transicionar(pedido.id(), MotivoTransicao.PAGAMENTO_APROVADO);
    final int mensagens = outbox(pedido.id()).size();

    awaitProcessed(send(1, pedido.reservaId(), "reservation.expired"));

    assertThat(estado(pedido.id())).isEqualTo("PAGO");
    assertThat(historico(pedido.id()).getLast())
        .isEqualTo(new Linha("PAGO", "EXPIRADO", false, "RESERVA_EXPIRADA"));
    assertThat(outbox(pedido.id())).hasSize(mensagens);
  }

  // ---------------------------------------------------------------- failures

  @Test
  void invalidMessageGoesStraightToTheDeadLetterTopic() throws Exception {
    String key = "bad-" + UUID.randomUUID();

    PRODUCER.send(new ProducerRecord<>(TOPIC, 2, key, "{malformed")).get(10, TimeUnit.SECONDS);

    List<ConsumerRecord<String, String>> mortas = readDlt(r -> key.equals(r.key()));
    assertThat(mortas).hasSize(1);
    assertThat(mortas.get(0).partition()).isEqualTo(2);
  }

  @Test
  void transientFailureIsRetriedThenSentToTheDeadLetterTopic() throws Exception {
    String database = newDatabase();
    try (ConfigurableApplicationContext failing =
        start(database, "checkout-retry-" + UUID.randomUUID(), true)) {
      Pedido pedido = criar(failing);

      String eventId = send(4, pedido.reservaId(), "reservation.expired");

      List<ConsumerRecord<String, String>> mortas =
          readDlt(r -> r.value() != null && r.value().contains(eventId));
      assertThat(mortas).hasSize(1);
      assertThat(mortas.get(0).partition()).isEqualTo(4);
      // One attempt and three retries. The new consumer group also reads the messages of the
      // other tests, so the attempts are counted per message.
      assertThat(FAILED_ATTEMPTS.get(eventId)).hasValue(4);
      JdbcClient jdbc = failing.getBean(JdbcClient.class);
      assertThat(
              jdbc.sql("SELECT estado FROM pedido WHERE id = :id")
                  .param("id", pedido.id())
                  .query(String.class)
                  .single())
          .isEqualTo("RESERVADO");
      assertThat(jdbc.sql("SELECT count(*) FROM evento_processado").query(Long.class).single())
          .isZero();
    }
  }

  /** Attempts of the store of processed messages that always fails, as a database outage would. */
  static final Map<String, AtomicInteger> FAILED_ATTEMPTS = new ConcurrentHashMap<>();

  /**
   * Registers that failing store as the primary one. It is registered by hand, and not as a nested
   * {@code @Configuration}, so that the component scan of the other contexts does not pick it up.
   */
  static void failingEventoProcessado(ConfigurableApplicationContext context) {
    ((GenericApplicationContext) context)
        .registerBean(
            "failingEventoProcessadoRepository",
            EventoProcessadoRepository.class,
            () ->
                (consumidor, eventoId, origem, processadoEm) -> {
                  FAILED_ATTEMPTS
                      .computeIfAbsent(eventoId, id -> new AtomicInteger())
                      .incrementAndGet();
                  throw new IllegalStateException("database unavailable");
                },
            definition -> definition.setPrimary(true));
  }

  // ---------------------------------------------------------------- fixtures

  record Pedido(UUID id, UUID reservaId) {}

  record Linha(String origem, String destino, boolean aceita, String motivo) {}

  static ConfigurableApplicationContext start(String dbUrl, String group, boolean failing) {
    return new SpringApplicationBuilder(CheckoutApplication.class)
        .initializers(
            context -> {
              context.getBeanFactory().registerSingleton("clock", CLOCK);
              if (failing) {
                failingEventoProcessado(context);
              }
            })
        .run(
            "--DB_URL=" + dbUrl,
            "--DB_USER=" + PG.getUsername(),
            "--DB_PASSWORD=" + PG.getPassword(),
            "--PORT=0",
            "--KEYCLOAK_ISSUER_URI=" + ISSUER,
            "--KEYCLOAK_JWK_SET_URI=http://localhost:" + JWKS.getAddress().getPort() + "/certs",
            "--KAFKA_BOOTSTRAP_SERVERS=" + KAFKA.getBootstrapServers(),
            "--PAGAMENTO_WEBHOOK_SECRET=segredo-de-teste-com-mais-de-32-bytes",
            "--INVENTARIO_URL=http://localhost:" + INVENTARIO.getAddress().getPort(),
            // These tests read the outbox table; publishing it is US-31's OutboxRelayIT.
            "--outbox.relay.enabled=false",
            "--spring.kafka.listener.auto-startup=true",
            "--spring.kafka.consumer.group-id=" + group,
            "--consumer.retry.initial-interval-ms=50");
  }

  /** Creates over HTTP the order of a new active reservation of the fake Inventário. */
  static Pedido criar(ConfigurableApplicationContext service) throws Exception {
    UUID reservaId = UUID.randomUUID();
    UUID eventoId = UUID.randomUUID();
    UUID setor = UUID.randomUUID();
    Instant agora = CLOCK.instant();
    INVENTARIO_ROUTES.put(
        "/api/inventario/reservas/" + reservaId,
        """
        {"id":"%s","eventoId":"%s","estado":"ATIVA","criadaEm":"%s","expiraEm":"%s",
         "encerradaEm":null,"valorTotal":120.00,
         "itens":[{"setorId":"%s","loteId":"%s","assentoId":null,"precoUnitario":120.00}]}
        """
            .formatted(
                reservaId,
                eventoId,
                agora,
                agora.plus(Duration.ofMinutes(10)),
                setor,
                UUID.randomUUID()));
    INVENTARIO_ROUTES.put(
        "/api/inventario/catalogo/eventos/" + eventoId,
        """
        {"evento":{"id":"%s","nome":"Festival de Verão","descricao":"Festival",
                   "categoria":"Música","dataHora":"2027-01-15T22:00:00Z",
                   "local":"Arena Porto Alegre","cidade":"Porto Alegre","imagemUrl":null,
                   "aberturaVendasEm":"2026-11-01T12:00:00Z"},
         "setores":[{"id":"%s","nome":"Pista","tipo":"PISTA","capacidade":100,
                     "assentosLivres":null,"loteVigente":null,"disponivel":true}]}
        """
            .formatted(eventoId, setor));
    String port = service.getEnvironment().getProperty("local.server.port");
    HttpResponse<String> response =
        HTTP.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + PEDIDOS))
                .header("Authorization", "Bearer " + token(UUID.randomUUID()))
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString("{\"reservaId\":\"" + reservaId + "\"}"))
                .build(),
            HttpResponse.BodyHandlers.ofString());
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    return new Pedido(
        UUID.fromString(JSON.readTree(response.body()).path("id").asString()), reservaId);
  }

  static TransicaoPedido transicionar(UUID pedidoId, MotivoTransicao motivo) {
    CLOCK.advance(Duration.ofMillis(1));
    return PEDIDO_SERVICE.transicionar(pedidoId, motivo);
  }

  /** Publishes a reservation event as the outbox of the Inventário does; returns its eventId. */
  static String send(int partition, UUID reservaId, String eventType) throws Exception {
    String eventId = UUID.randomUUID().toString();
    sendRaw(partition, reservaId, message(eventId, eventType, reservaId));
    return eventId;
  }

  static void sendRaw(int partition, UUID reservaId, String message) throws Exception {
    // The consumer stamps the transition with the clock: one millisecond later keeps the history
    // in a clear order.
    CLOCK.advance(Duration.ofMillis(1));
    PRODUCER
        .send(new ProducerRecord<>(TOPIC, partition, reservaId.toString(), message))
        .get(10, TimeUnit.SECONDS);
  }

  /** The envelope and payload of section 5.2 of docs/estrutura-mensageria-kafka.md. */
  static String message(String eventId, String eventType, UUID reservaId) {
    String estado =
        switch (eventType) {
          case "reservation.expired" -> "EXPIRADA";
          case "reservation.cancelled" -> "CANCELADA";
          default -> "ATIVA";
        };
    String text =
        """
        {"eventId":"%s","eventType":"%s","schemaVersion":1,"timestamp":"2026-12-01T12:10:00Z",
         "source":"inventario","aggregateId":"%s",
         "payload":{"reservaId":"%s","eventoId":"%s","clienteId":"%s","estado":"%s",
                    "criadaEm":"2026-12-01T12:00:00Z","expiraEm":"2026-12-01T12:10:00Z",
                    "encerradaEm":null,"itens":[]}}
        """
            .formatted(
                eventId,
                eventType,
                reservaId,
                reservaId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                estado);
    return text;
  }

  static void awaitProcessed(String eventId) throws InterruptedException {
    await("message " + eventId + " to be processed", () -> processados(eventId) == 1);
  }

  static long processados(String eventId) {
    return JDBC.sql(
            "SELECT count(*) FROM evento_processado WHERE consumidor = 'checkout'"
                + " AND evento_id = :id AND origem = 'inventario.reservas'")
        .param("id", eventId)
        .query(Long.class)
        .single();
  }

  static String estado(UUID pedidoId) {
    return JDBC.sql("SELECT estado FROM pedido WHERE id = :id")
        .param("id", pedidoId)
        .query(String.class)
        .single();
  }

  static List<Linha> historico(UUID pedidoId) {
    return JDBC.sql(
            """
            SELECT estado_origem, estado_destino, aceita, motivo FROM historico_pedido
            WHERE pedido_id = :id ORDER BY ocorrido_em, id
            """)
        .param("id", pedidoId)
        .query(
            (row, rowNumber) ->
                new Linha(
                    row.getString("estado_origem"),
                    row.getString("estado_destino"),
                    row.getBoolean("aceita"),
                    row.getString("motivo")))
        .list();
  }

  /** The outbox messages of an order, as {"tipo": ..., "payload": {...}}, oldest first. */
  static List<JsonNode> outbox(UUID pedidoId) {
    return JDBC
        .sql(
            """
            SELECT json_build_object('tipo', tipo_evento, 'payload', payload)::text FROM outbox
            WHERE agregado_id = :id ORDER BY sequencia
            """)
        .param("id", pedidoId)
        .query(String.class)
        .list()
        .stream()
        .map(JSON::readTree)
        .toList();
  }

  static List<ConsumerRecord<String, String>> readDlt(
      Predicate<ConsumerRecord<String, String>> wanted) {
    List<ConsumerRecord<String, String>> records = new ArrayList<>();
    try (KafkaConsumer<String, String> consumer =
        new KafkaConsumer<>(
            Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "dlt-check-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer())) {
      consumer.subscribe(List.of(DLT));
      Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
      while (records.isEmpty() && Instant.now().isBefore(deadline)) {
        consumer
            .poll(Duration.ofMillis(250))
            .forEach(
                r -> {
                  if (wanted.test(r)) {
                    records.add(r);
                  }
                });
      }
      // A second message for the same key would arrive with the first; poll a little longer.
      consumer
          .poll(Duration.ofMillis(500))
          .forEach(
              r -> {
                if (wanted.test(r)) {
                  records.add(r);
                }
              });
    }
    return records;
  }

  static void await(String what, BooleanSupplier condition) throws InterruptedException {
    Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
    while (!condition.getAsBoolean()) {
      if (Instant.now().isAfter(deadline)) {
        throw new AssertionError("timed out waiting for " + what);
      }
      Thread.sleep(50);
    }
  }

  static String newDatabase() throws Exception {
    String name = "retry_" + UUID.randomUUID().toString().replace("-", "");
    try (Connection connection =
            DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE DATABASE " + name);
    }
    return "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/" + name;
  }

  // ---------------------------------------------------------------- Keycloak and Inventário

  static String token(UUID sub) throws Exception {
    Instant now = Instant.now();
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .issuer(ISSUER)
            .subject(sub.toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
            .claim("realm_access", Map.of("roles", List.of("CLIENTE")))
            .claim("name", "Maria Silva")
            .claim("email", "maria@example.com")
            .build();
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(REALM_KEY.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(REALM_KEY));
    return jwt.serialize();
  }

  static HttpServer jwksServer(RSAKey key) throws IOException {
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

  /** Answers each path registered in INVENTARIO_ROUTES with 200, and 404 otherwise. */
  static HttpServer inventarioServer() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String body = INVENTARIO_ROUTES.get(exchange.getRequestURI().getPath());
          byte[] bytes = (body == null ? "{}" : body).getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(body == null ? 404 : 200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.setExecutor(Executors.newFixedThreadPool(4));
    server.start();
    return server;
  }
}
