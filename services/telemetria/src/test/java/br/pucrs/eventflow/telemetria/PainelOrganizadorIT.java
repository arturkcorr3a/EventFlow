package br.pucrs.eventflow.telemetria;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.telemetria.application.PainelOrganizadorService;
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
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Integration tests for US-43: organizer-scoped REST API, ownership isolation (404), query-param
 * WebSocket authentication and owner enforcement on WebSocket.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class PainelOrganizadorIT {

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
  private final JsonMapper json = JsonMapper.builder().build();

  @BeforeAll
  static void start() throws Exception {
    try (AdminClient admin =
        AdminClient.create(
            Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
      admin
          .createTopics(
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
                  new NewTopic("telemetria.navegacao.DLT", 6, (short) 1)))
          .all()
          .get(30, TimeUnit.SECONDS);
    }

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
                "--KAFKA_BOOTSTRAP_SERVERS=" + KAFKA.getBootstrapServers(),
                "--eventflow.telemetria.kafka.retry.initial-interval-ms=50");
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
  void listsOnlyOwnEventsAndIsolatesMetricsBetweenOrganizers() throws Exception {
    UUID orgA = UUID.randomUUID();
    UUID orgB = UUID.randomUUID();
    UUID eventA = UUID.randomUUID();
    UUID eventB = UUID.randomUUID();
    UUID setorA = UUID.randomUUID();

    send(
        "inventario.eventos",
        eventA.toString(),
        eventPublishedJson(eventA, orgA, "Show A", setorA, 80));
    send(
        "inventario.eventos",
        eventB.toString(),
        eventPublishedJson(eventB, orgB, "Show B", UUID.randomUUID(), 50));

    PainelOrganizadorService painelService = service.getBean(PainelOrganizadorService.class);
    awaitCondition(
        () ->
            painelService.pertenceAoOrganizador(eventA, orgA)
                && painelService.pertenceAoOrganizador(eventB, orgB));

    send(
        "checkout.pedidos",
        eventA.toString(),
        orderPaidJson(eventA, setorA, "200.00", "2026-12-01T18:00:10Z"));
    awaitCondition(
        () ->
            painelService
                .consultarPainel(eventA, orgA, null, null)
                .map(p -> p.acumulado().pedidosPagos() == 1)
                .orElse(false));

    String tokenA = signToken(orgA, List.of("ORGANIZADOR"));
    String tokenB = signToken(orgB, List.of("ORGANIZADOR"));
    String clientToken = signToken(UUID.randomUUID(), List.of("CLIENTE"));

    assertThat(get("/api/telemetria/organizador/eventos", clientToken).statusCode()).isEqualTo(403);

    HttpResponse<String> listA = get("/api/telemetria/organizador/eventos", tokenA);
    assertThat(listA.statusCode()).isEqualTo(200);
    JsonNode listNode = json.readTree(listA.body());
    assertThat(listNode).hasSize(1);
    assertThat(listNode.get(0).path("eventoId").asString()).isEqualTo(eventA.toString());

    HttpResponse<String> metricsA =
        get("/api/telemetria/organizador/eventos/" + eventA + "/metricas", tokenA);
    assertThat(metricsA.statusCode()).isEqualTo(200);
    JsonNode metricsNode = json.readTree(metricsA.body());
    assertThat(metricsNode.path("eventoNome").asString()).isEqualTo("Show A");
    assertThat(metricsNode.path("acumulado").path("receita").decimalValue())
        .isEqualByComparingTo("200.00");
    assertThat(metricsNode.path("janelas")).hasSize(1);

    // Organizer B must get 404 on Organizer A's event.
    assertThat(
            get("/api/telemetria/organizador/eventos/" + eventA + "/metricas", tokenB).statusCode())
        .isEqualTo(404);
  }

  @Test
  void webSocketSupportsQueryTokenAndRejectsOtherOrganizer() throws Exception {
    UUID orgA = UUID.randomUUID();
    UUID orgB = UUID.randomUUID();
    UUID eventA = UUID.randomUUID();
    UUID setorA = UUID.randomUUID();

    send(
        "inventario.eventos",
        eventA.toString(),
        eventPublishedJson(eventA, orgA, "WS Event", setorA, 50));
    PainelOrganizadorService painelService = service.getBean(PainelOrganizadorService.class);
    awaitCondition(() -> painelService.pertenceAoOrganizador(eventA, orgA));

    String port = service.getEnvironment().getProperty("local.server.port");
    String tokenA = signToken(orgA, List.of("ORGANIZADOR"));
    String tokenB = signToken(orgB, List.of("ORGANIZADOR"));

    // Organizer B is closed with POLICY_VIOLATION (1008).
    CompletableFuture<Integer> foreignCloseCode = new CompletableFuture<>();
    http.newWebSocketBuilder()
        .buildAsync(
            URI.create(
                "ws://localhost:"
                    + port
                    + "/api/telemetria/organizador/eventos/"
                    + eventA
                    + "/ws?access_token="
                    + URLEncoder.encode(tokenB, StandardCharsets.UTF_8)),
            new WebSocket.Listener() {
              @Override
              public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
                foreignCloseCode.complete(statusCode);
                return null;
              }
            })
        .get(10, TimeUnit.SECONDS);
    assertThat(foreignCloseCode.get(10, TimeUnit.SECONDS)).isEqualTo(1008);

    // Organizer A connects with ?access_token=... and receives live updates.
    BlockingQueue<String> messages = new LinkedBlockingQueue<>();
    WebSocket wsA =
        http.newWebSocketBuilder()
            .buildAsync(
                URI.create(
                    "ws://localhost:"
                        + port
                        + "/api/telemetria/organizador/eventos/"
                        + eventA
                        + "/ws?access_token="
                        + URLEncoder.encode(tokenA, StandardCharsets.UTF_8)),
                new WebSocket.Listener() {
                  private final StringBuilder buffer = new StringBuilder();

                  @Override
                  public CompletionStage<?> onText(
                      WebSocket webSocket, CharSequence data, boolean last) {
                    buffer.append(data);
                    if (last) {
                      messages.add(buffer.toString());
                      buffer.setLength(0);
                    }
                    webSocket.request(1);
                    return null;
                  }
                })
            .get(10, TimeUnit.SECONDS);
    try {
      send(
          "checkout.pedidos",
          eventA.toString(),
          orderPaidJson(eventA, setorA, "120.00", "2026-12-01T19:00:05Z"));
      String payload = messages.poll(20, TimeUnit.SECONDS);
      assertThat(payload).isNotNull();
      assertThat(json.readTree(payload).path("acumulado").path("receita").decimalValue())
          .isEqualByComparingTo("120.00");
    } finally {
      wsA.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
    }
  }

  private HttpResponse<String> get(String path, String token) throws Exception {
    String port = service.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (token != null) {
      req.header("Authorization", "Bearer " + token);
    }
    return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static void send(String topic, String key, String value) throws Exception {
    producer.send(new ProducerRecord<>(topic, key, value)).get(10, TimeUnit.SECONDS);
  }

  private static String eventPublishedJson(
      UUID eventoId, UUID orgId, String nome, UUID setorId, int cap) {
    String body =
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
            "nome": "%s",
            "dataHora": "2027-01-15T22:00:00Z",
            "local": "Arena",
            "setores": [
              {"setorId": "%s", "nome": "Pista", "tipo": "PISTA", "capacidade": %d}
            ]
          }
        }
        """
            .formatted(UUID.randomUUID(), eventoId, eventoId, orgId, nome, setorId, cap);
    return body;
  }

  private static String orderPaidJson(UUID eventoId, UUID setorId, String valor, String pagoEm) {
    UUID pedidoId = UUID.randomUUID();
    String body =
        """
        {
          "eventId": "%s",
          "eventType": "order.paid",
          "schemaVersion": 1,
          "timestamp": "%s",
          "source": "checkout",
          "aggregateId": "%s",
          "payload": {
            "pedidoId": "%s",
            "reservaId": "%s",
            "eventoId": "%s",
            "clienteId": "%s",
            "valorTotal": %s,
            "pagoEm": "%s",
            "itens": [
              {
                "itemPedidoId": "%s",
                "setorId": "%s",
                "setorNome": "Pista",
                "assentoId": null,
                "assentoRotulo": null,
                "precoUnitario": %s
              }
            ]
          }
        }
        """
            .formatted(
                UUID.randomUUID(),
                pagoEm,
                pedidoId,
                pedidoId,
                UUID.randomUUID(),
                eventoId,
                UUID.randomUUID(),
                valor,
                pagoEm,
                UUID.randomUUID(),
                setorId,
                valor);
    return body;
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
}
