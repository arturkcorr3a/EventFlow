package br.pucrs.eventflow.telemetria;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.telemetria.application.ManipuladorEventoDominio;
import br.pucrs.eventflow.telemetria.domain.EventoReserva;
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
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.admin.AdminClient;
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
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * End-to-end integration tests for US-41 using real PostgreSQL and Apache Kafka containers:
 * asynchronous navigation collection, consumption of all 5 topics, idempotency, ignored types,
 * broker outage resilience, exponential retry and DLT routing.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class IngestaoTelemetriaIT {

  private static final String ISSUER = "http://localhost:8180/realms/eventflow";

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  private static RSAKey realmKey;
  private static HttpServer jwksServer;
  private static ConfigurableApplicationContext service;
  private static KafkaProducer<String, String> producer;

  private final HttpClient http = HttpClient.newHttpClient();

  @BeforeAll
  static void start() throws Exception {
    createTopics();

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

    producer =
        new KafkaProducer<>(
            Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName(),
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName()));

    service = startService(KAFKA.getBootstrapServers(), true);
  }

  @AfterAll
  static void stop() {
    if (service != null) {
      service.close();
    }
    if (producer != null) {
      producer.close();
    }
    if (jwksServer != null) {
      jwksServer.stop(0);
    }
  }

  @Test
  void anonymousNavigationBatchIsPublishedAndConsumedIdempotently() throws Exception {
    UUID eventoId = UUID.randomUUID();
    UUID setorId = UUID.randomUUID();
    String body =
        """
        {
          "sessaoId": "sess-anon-1",
          "eventos": [
            {"eventoId": "%s", "tipo": "VISUALIZACAO_EVENTO"},
            {"eventoId": "%s", "tipo": "SELECAO_ASSENTO", "setorId": "%s"}
          ]
        }
        """
            .formatted(eventoId, eventoId, setorId);

    HttpResponse<String> response = post(service, "/api/telemetria/navegacao", body, null);
    assertThat(response.statusCode()).isEqualTo(202);

    JdbcClient jdbc = service.getBean(JdbcClient.class);
    awaitCondition(
        () ->
            jdbc.sql("SELECT count(*) FROM evento_navegacao WHERE sessao_id = 'sess-anon-1'")
                    .query(Long.class)
                    .single()
                == 2L);

    Long anonymousCount =
        jdbc.sql(
                "SELECT count(*) FROM evento_navegacao WHERE sessao_id = 'sess-anon-1'"
                    + " AND cliente_id IS NULL")
            .query(Long.class)
            .single();
    assertThat(anonymousCount).isEqualTo(2L);
  }

  @Test
  void authenticatedNavigationBatchRecordsClienteIdFromJwt() throws Exception {
    UUID clienteId = UUID.randomUUID();
    UUID eventoId = UUID.randomUUID();
    String token = signToken(clienteId, List.of("CLIENTE"));
    String body =
        """
        {
          "sessaoId": "sess-auth-1",
          "eventos": [
            {"eventoId": "%s", "tipo": "INICIO_CHECKOUT"}
          ]
        }
        """
            .formatted(eventoId);

    HttpResponse<String> response = post(service, "/api/telemetria/navegacao", body, token);
    assertThat(response.statusCode()).isEqualTo(202);

    JdbcClient jdbc = service.getBean(JdbcClient.class);
    awaitCondition(
        () ->
            jdbc.sql("SELECT count(*) FROM evento_navegacao WHERE sessao_id = 'sess-auth-1'")
                    .query(Long.class)
                    .single()
                == 1L);

    UUID storedClienteId =
        jdbc.sql("SELECT cliente_id FROM evento_navegacao WHERE sessao_id = 'sess-auth-1'")
            .query(UUID.class)
            .single();
    assertThat(storedClienteId).isEqualTo(clienteId);
  }

  @Test
  void invalidNavigationBatchReturnsBadRequest() throws Exception {
    String emptyBatch = "{\"sessaoId\":\"sess-bad\",\"eventos\":[]}";
    String missingSetor =
        """
        {"sessaoId":"sess-bad","eventos":[{"eventoId":"%s","tipo":"SELECAO_ASSENTO"}]}
        """
            .formatted(UUID.randomUUID());

    assertThat(post(service, "/api/telemetria/navegacao", emptyBatch, null).statusCode())
        .isEqualTo(400);
    assertThat(post(service, "/api/telemetria/navegacao", missingSetor, null).statusCode())
        .isEqualTo(400);
  }

  @Test
  void navigationCollectionReturnsAcceptedEvenWhenKafkaIsUnavailable() throws Exception {
    try (ConfigurableApplicationContext brokerDown = startService("localhost:1", false)) {
      String body =
          """
          {"sessaoId":"sess-down","eventos":[{"eventoId":"%s","tipo":"VISUALIZACAO_EVENTO"}]}
          """
              .formatted(UUID.randomUUID());

      HttpResponse<String> response = post(brokerDown, "/api/telemetria/navegacao", body, null);
      assertThat(response.statusCode()).isEqualTo(202);
    }
  }

  @Test
  void eventPublishedPopulatesEventoRefAndSetorRef() throws Exception {
    UUID eventId = UUID.randomUUID();
    UUID eventoId = UUID.randomUUID();
    UUID orgId = UUID.randomUUID();
    UUID setor1 = UUID.randomUUID();
    UUID setor2 = UUID.randomUUID();
    String json =
        """
        {
          "eventId": "%s",
          "eventType": "event.published",
          "schemaVersion": 1,
          "timestamp": "2026-12-01T15:00:00Z",
          "source": "inventario",
          "aggregateId": "%s",
          "payload": {
            "eventoId": "%s",
            "organizadorUsuarioId": "%s",
            "nome": "Festival de Verão",
            "dataHora": "2027-01-15T22:00:00Z",
            "local": "Arena Porto Alegre",
            "setores": [
              {"setorId": "%s", "nome": "Pista", "tipo": "PISTA", "capacidade": 1000},
              {"setorId": "%s", "nome": "Cadeira", "tipo": "NUMERADO", "capacidade": 200}
            ]
          }
        }
        """
            .formatted(eventId, eventoId, eventoId, orgId, setor1, setor2);

    send("inventario.eventos", 0, eventoId.toString(), json);

    JdbcClient jdbc = service.getBean(JdbcClient.class);
    awaitCondition(
        () ->
            jdbc.sql("SELECT count(*) FROM evento_ref WHERE evento_id = :id")
                    .param("id", eventoId)
                    .query(Long.class)
                    .single()
                == 1L);

    Long setoresCount =
        jdbc.sql("SELECT count(*) FROM setor_ref WHERE evento_id = :id")
            .param("id", eventoId)
            .query(Long.class)
            .single();
    assertThat(setoresCount).isEqualTo(2L);
  }

  @Test
  void domainTopicsAreConsumedIdempotentlyAndUnhandledTypesAreIgnored() throws Exception {
    UUID resEventId = UUID.randomUUID();
    UUID agg = UUID.randomUUID();

    String resJson =
        """
        {
          "eventId": "%1$s",
          "eventType": "reservation.created",
          "schemaVersion": 1,
          "timestamp": "2026-12-01T15:00:00Z",
          "source": "inventario",
          "aggregateId": "%2$s",
          "payload": {
            "reservaId": "%2$s",
            "eventoId": "%2$s",
            "clienteId": "%2$s",
            "estado": "ATIVA",
            "criadaEm": "2026-12-01T15:00:00Z",
            "expiraEm": "2026-12-01T15:10:00Z",
            "encerradaEm": null,
            "itens": [
              {"setorId": "%2$s", "loteId": "%2$s", "assentoId": null, "precoUnitario": 100.00}
            ]
          }
        }
        """
            .formatted(resEventId, agg);

    // Send the same reservation event twice to prove idempotency.
    send("inventario.reservas", 0, agg.toString(), resJson);
    send("inventario.reservas", 0, agg.toString(), resJson);

    UUID statusEventId = UUID.randomUUID();
    String ignoredStatusJson =
        """
        {
          "eventId": "%1$s",
          "eventType": "order.status-changed",
          "schemaVersion": 1,
          "timestamp": "2026-12-01T15:01:00Z",
          "source": "checkout",
          "aggregateId": "%2$s",
          "payload": {
            "pedidoId": "%2$s",
            "estadoOrigem": "AGUARDANDO",
            "estadoDestino": "RESERVADO"
          }
        }
        """
            .formatted(statusEventId, agg);
    send("checkout.pedidos", 0, agg.toString(), ignoredStatusJson);

    UUID paidEventId = UUID.randomUUID();
    String paidJson =
        """
        {
          "eventId": "%1$s",
          "eventType": "order.paid",
          "schemaVersion": 1,
          "timestamp": "2026-12-01T15:02:00Z",
          "source": "checkout",
          "aggregateId": "%2$s",
          "payload": {
            "pedidoId": "%2$s",
            "reservaId": "%2$s",
            "eventoId": "%2$s",
            "clienteId": "%2$s",
            "valorTotal": 100.00,
            "pagoEm": "2026-12-01T15:02:00Z",
            "itens": [
              {
                "itemPedidoId": "%2$s",
                "setorId": "%2$s",
                "setorNome": "Pista",
                "assentoId": null,
                "assentoRotulo": null,
                "precoUnitario": 100.00
              }
            ]
          }
        }
        """
            .formatted(paidEventId, agg);
    send("checkout.pedidos", 0, agg.toString(), paidJson);

    UUID ticketEventId = UUID.randomUUID();
    String ticketJson =
        """
        {
          "eventId": "%1$s",
          "eventType": "ticket.issued",
          "schemaVersion": 1,
          "timestamp": "2026-12-01T15:03:00Z",
          "source": "emissao",
          "aggregateId": "%2$s",
          "payload": {
            "pedidoId": "%2$s",
            "eventoId": "%2$s",
            "clienteId": "%2$s",
            "emitidoEm": "2026-12-01T15:03:00Z",
            "ingressos": [
              {
                "ingressoId": "%2$s",
                "itemPedidoId": "%2$s",
                "setorId": "%2$s",
                "assentoId": null,
                "codigo": "EF-999"
              }
            ]
          }
        }
        """
            .formatted(ticketEventId, agg);
    send("emissao.ingressos", 0, agg.toString(), ticketJson);

    JdbcClient jdbc = service.getBean(JdbcClient.class);
    awaitCondition(
        () ->
            processedCount(jdbc, resEventId) == 1L
                && processedCount(jdbc, paidEventId) == 1L
                && processedCount(jdbc, ticketEventId) == 1L);

    assertThat(processedCount(jdbc, statusEventId)).isZero();
  }

  @Test
  void invalidMessagesGoDirectlyToDltOnSamePartition() throws Exception {
    int partition = 2;
    String key = "bad-" + UUID.randomUUID();
    send("checkout.pedidos", partition, key, "{malformed-json");

    List<ConsumerRecord<String, String>> dltRecords =
        consumeDlt("checkout.pedidos.DLT", 1, r -> key.equals(r.key()));
    assertThat(dltRecords).hasSize(1);
    assertThat(dltRecords.get(0).partition()).isEqualTo(partition);
  }

  @Test
  void transientFailureIsRetriedThreeTimesThenSentToDlt() throws Exception {
    FailingReservaHandler.ATTEMPTS.set(0);
    String retryDbUrl = newDatabase();
    String uniqueGroup = "telemetria-retry-" + UUID.randomUUID();
    try (ConfigurableApplicationContext retryCtx =
        new SpringApplicationBuilder(TelemetriaApplication.class, FailingHandlerConfig.class)
            .run(
                "--DB_URL=" + retryDbUrl,
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                "--KEYCLOAK_JWK_SET_URI=http://localhost:"
                    + jwksServer.getAddress().getPort()
                    + "/certs",
                "--KAFKA_BOOTSTRAP_SERVERS=" + KAFKA.getBootstrapServers(),
                "--spring.kafka.consumer.group-id=" + uniqueGroup,
                "--eventflow.telemetria.kafka.retry.initial-interval-ms=50",
                "--eventflow.telemetria.kafka.retry.multiplier=2.0",
                "--eventflow.telemetria.kafka.retry.max-attempts=3")) {

      UUID eventId = UUID.randomUUID();
      UUID agg = UUID.randomUUID();
      int partition = 1;
      String key = "retry-" + agg;
      String resJson =
          """
          {
            "eventId": "%1$s",
            "eventType": "reservation.expired",
            "schemaVersion": 1,
            "timestamp": "2026-12-01T15:10:00Z",
            "source": "inventario",
            "aggregateId": "%2$s",
            "payload": {
              "reservaId": "%2$s",
              "eventoId": "%2$s",
              "clienteId": "%2$s",
              "estado": "EXPIRADA",
              "criadaEm": "2026-12-01T15:00:00Z",
              "expiraEm": "2026-12-01T15:10:00Z",
              "encerradaEm": "2026-12-01T15:10:00Z",
              "itens": [
                {"setorId": "%2$s", "loteId": "%2$s", "assentoId": null, "precoUnitario": 50.00}
              ]
            }
          }
          """
              .formatted(eventId, agg);

      send("inventario.reservas", partition, key, resJson);

      List<ConsumerRecord<String, String>> dltRecords =
          consumeDlt("inventario.reservas.DLT", 1, r -> key.equals(r.key()));
      assertThat(dltRecords).hasSize(1);
      assertThat(dltRecords.get(0).partition()).isEqualTo(partition);
      // 1 initial attempt + 3 retries = 4 total invocations.
      assertThat(FailingReservaHandler.ATTEMPTS.get()).isEqualTo(4);
    }
  }

  private static long processedCount(JdbcClient jdbc, UUID eventId) {
    return jdbc.sql(
            "SELECT count(*) FROM evento_processado WHERE consumidor = 'telemetria'"
                + " AND evento_id = :id")
        .param("id", eventId.toString())
        .query(Long.class)
        .single();
  }

  private static void createTopics() throws Exception {
    try (AdminClient admin =
        AdminClient.create(
            Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
      List<NewTopic> topics =
          List.of(
              new NewTopic("inventario.eventos", 3, (short) 1),
              new NewTopic("inventario.eventos.DLT", 3, (short) 1),
              new NewTopic("inventario.reservas", 6, (short) 1),
              new NewTopic("inventario.reservas.DLT", 6, (short) 1),
              new NewTopic("checkout.pedidos", 6, (short) 1),
              new NewTopic("checkout.pedidos.DLT", 6, (short) 1),
              new NewTopic("emissao.ingressos", 3, (short) 1),
              new NewTopic("emissao.ingressos.DLT", 3, (short) 1),
              new NewTopic("telemetria.navegacao", 6, (short) 1),
              new NewTopic("telemetria.navegacao.DLT", 6, (short) 1));
      admin.createTopics(topics).all().get(30, TimeUnit.SECONDS);
    }
  }

  private static ConfigurableApplicationContext startService(
      String bootstrapServers, boolean startListeners) {
    return new SpringApplicationBuilder(TelemetriaApplication.class)
        .run(
            "--DB_URL=" + PG.getJdbcUrl(),
            "--DB_USER=" + PG.getUsername(),
            "--DB_PASSWORD=" + PG.getPassword(),
            "--PORT=0",
            "--KEYCLOAK_ISSUER_URI=" + ISSUER,
            "--KEYCLOAK_JWK_SET_URI=http://localhost:"
                + jwksServer.getAddress().getPort()
                + "/certs",
            "--KAFKA_BOOTSTRAP_SERVERS=" + bootstrapServers,
            "--spring.kafka.listener.auto-startup=" + startListeners,
            "--eventflow.telemetria.kafka.retry.initial-interval-ms=50");
  }

  private static void send(String topic, int partition, String key, String value) throws Exception {
    producer.send(new ProducerRecord<>(topic, partition, key, value)).get(10, TimeUnit.SECONDS);
  }

  private List<ConsumerRecord<String, String>> consumeDlt(
      String dltTopic,
      int expected,
      java.util.function.Predicate<ConsumerRecord<String, String>> wanted) {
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
      consumer.subscribe(List.of(dltTopic));
      long deadline = System.currentTimeMillis() + 30_000;
      while (records.size() < expected && System.currentTimeMillis() < deadline) {
        consumer
            .poll(Duration.ofMillis(250))
            .forEach(
                record -> {
                  if (wanted.test(record)) {
                    records.add(record);
                  }
                });
      }
    }
    return records;
  }

  private HttpResponse<String> post(
      ConfigurableApplicationContext ctx, String path, String body, String token) throws Exception {
    String port = ctx.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder req =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
    if (token != null) {
      req.header("Authorization", "Bearer " + token);
    }
    return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static String signToken(UUID subject, List<String> roles) throws Exception {
    Instant now = Instant.now();
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .issuer(ISSUER)
            .subject(subject.toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
            .claim("realm_access", Map.of("roles", roles))
            .build();
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(realmKey.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(realmKey));
    return jwt.serialize();
  }

  private static String newDatabase() throws Exception {
    String name = "retry_" + UUID.randomUUID().toString().replace("-", "");
    try (var connection =
            java.sql.DriverManager.getConnection(
                PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
        var statement = connection.createStatement()) {
      statement.execute("CREATE DATABASE " + name);
    }
    return "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/" + name;
  }

  private static void awaitCondition(java.util.function.BooleanSupplier condition)
      throws Exception {
    long deadline = System.currentTimeMillis() + 30_000;
    while (System.currentTimeMillis() < deadline) {
      if (condition.getAsBoolean()) {
        return;
      }
      Thread.sleep(100);
    }
    assertThat(condition.getAsBoolean()).as("condition timed out").isTrue();
  }

  @Configuration(proxyBeanMethods = false)
  static class FailingHandlerConfig {

    @Bean
    ManipuladorEventoDominio failingReservaHandler() {
      return new FailingReservaHandler();
    }
  }

  static class FailingReservaHandler implements ManipuladorEventoDominio {

    static final AtomicInteger ATTEMPTS = new AtomicInteger();

    @Override
    public void aoAlterarReserva(EventoReserva evento) {
      ATTEMPTS.incrementAndGet();
      throw new IllegalStateException("Simulated transient failure");
    }
  }
}
