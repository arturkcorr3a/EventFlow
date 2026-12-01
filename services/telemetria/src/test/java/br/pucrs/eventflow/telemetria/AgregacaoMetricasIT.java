package br.pucrs.eventflow.telemetria;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.telemetria.application.AgregadorMetricasService;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.MetricasAcumuladas;
import br.pucrs.eventflow.telemetria.domain.OcupacaoSetor;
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
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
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
 * End-to-end integration tests for US-42 with real PostgreSQL, real Apache Kafka and a real
 * WebSocket client: 1-minute windows, accumulated totals, conversion, sector occupancy, duplicate
 * reprocessing, out-of-order events and live WebSocket updates.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class AgregacaoMetricasIT {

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

  private final JsonMapper json = JsonMapper.builder().build();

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
  void aggregatesOneMinuteWindowsConversionAndSectorOccupancy() throws Exception {
    UUID eventoId = UUID.randomUUID();
    UUID setorPista = UUID.randomUUID();
    UUID setorVip = UUID.randomUUID();

    send(
        "inventario.eventos",
        eventoId.toString(),
        eventPublishedJson(UUID.randomUUID(), eventoId, setorPista, 100, setorVip, 50));

    String minute = "2026-12-01T15:10:15Z";
    for (int i = 0; i < 4; i++) {
      send(
          "telemetria.navegacao",
          "sess-" + i,
          navigationJson(
              UUID.randomUUID(), eventoId, "sess-" + i, "VISUALIZACAO_EVENTO", null, minute));
    }
    // SELECAO_ASSENTO must not increment visitas.
    send(
        "telemetria.navegacao",
        "sess-seat",
        navigationJson(
            UUID.randomUUID(), eventoId, "sess-seat", "SELECAO_ASSENTO", setorPista, minute));

    send(
        "inventario.reservas",
        eventoId.toString(),
        reservationJson(
            UUID.randomUUID(), eventoId, setorPista, "reservation.created", "ATIVA", minute, null));
    send(
        "inventario.reservas",
        eventoId.toString(),
        reservationJson(
            UUID.randomUUID(),
            eventoId,
            setorPista,
            "reservation.expired",
            "EXPIRADA",
            minute,
            minute));
    send(
        "inventario.reservas",
        eventoId.toString(),
        reservationJson(
            UUID.randomUUID(),
            eventoId,
            setorPista,
            "reservation.cancelled",
            "CANCELADA",
            minute,
            minute));

    send(
        "checkout.pedidos",
        eventoId.toString(),
        orderPaidJson(UUID.randomUUID(), eventoId, setorPista, "250.00", 2, minute));
    send(
        "emissao.ingressos",
        eventoId.toString(),
        ticketIssuedJson(UUID.randomUUID(), eventoId, setorPista, 2, minute));

    AgregadorMetricasService agregador = service.getBean(AgregadorMetricasService.class);
    awaitCondition(
        () -> {
          MetricasAcumuladas m = agregador.consultarAcumulado(eventoId);
          return m.visitas() == 4
              && m.pedidosPagos() == 1
              && m.ingressosVendidos() == 2
              && m.reservasCriadas() == 1
              && m.reservasExpiradas() == 1
              && m.reservasCanceladas() == 1
              && m.ocupacaoSetores().size() == 2;
        });

    MetricasAcumuladas acumulado = agregador.consultarAcumulado(eventoId);
    assertThat(acumulado.receita()).isEqualByComparingTo("250.00");
    assertThat(acumulado.taxaConversao()).isEqualByComparingTo("0.2500");

    OcupacaoSetor pista =
        acumulado.ocupacaoSetores().stream()
            .filter(s -> s.setorId().equals(setorPista))
            .findFirst()
            .orElseThrow();
    assertThat(pista.lugaresVendidos()).isEqualTo(2);
    assertThat(pista.capacidade()).isEqualTo(100);
    assertThat(pista.taxaOcupacao()).isEqualByComparingTo("0.0200");
  }

  @Test
  void reprocessingDuplicateEventsDoesNotDoubleTotals() throws Exception {
    UUID eventoId = UUID.randomUUID();
    UUID setorId = UUID.randomUUID();
    UUID navEventId = UUID.randomUUID();
    UUID paidEventId = UUID.randomUUID();
    String ts = "2026-12-01T16:00:10Z";

    String navJson =
        navigationJson(navEventId, eventoId, "sess-dup", "VISUALIZACAO_EVENTO", null, ts);
    String paidJson = orderPaidJson(paidEventId, eventoId, setorId, "150.00", 1, ts);

    send("telemetria.navegacao", "sess-dup", navJson);
    send("telemetria.navegacao", "sess-dup", navJson);
    send("checkout.pedidos", eventoId.toString(), paidJson);
    send("checkout.pedidos", eventoId.toString(), paidJson);

    AgregadorMetricasService agregador = service.getBean(AgregadorMetricasService.class);
    awaitCondition(
        () -> {
          MetricasAcumuladas m = agregador.consultarAcumulado(eventoId);
          return m.visitas() == 1 && m.pedidosPagos() == 1;
        });

    // Give any duplicate redelivery time to be consumed and discarded.
    Thread.sleep(500);
    MetricasAcumuladas acumulado = agregador.consultarAcumulado(eventoId);
    assertThat(acumulado.visitas()).isEqualTo(1);
    assertThat(acumulado.pedidosPagos()).isEqualTo(1);
    assertThat(acumulado.receita()).isEqualByComparingTo("150.00");
    assertThat(acumulado.ocupacaoSetores()).hasSize(1);
    assertThat(acumulado.ocupacaoSetores().get(0).lugaresVendidos()).isEqualTo(1);
  }

  @Test
  void outOfOrderEventsAreBucketedByEventTime() throws Exception {
    UUID eventoId = UUID.randomUUID();
    UUID setorId = UUID.randomUUID();

    // Later event arrives first, earlier event arrives second.
    send(
        "checkout.pedidos",
        eventoId.toString(),
        orderPaidJson(UUID.randomUUID(), eventoId, setorId, "180.00", 1, "2026-12-01T15:05:40Z"));
    send(
        "telemetria.navegacao",
        "sess-late",
        navigationJson(
            UUID.randomUUID(),
            eventoId,
            "sess-late",
            "VISUALIZACAO_EVENTO",
            null,
            "2026-12-01T15:02:15Z"));

    AgregadorMetricasService agregador = service.getBean(AgregadorMetricasService.class);
    awaitCondition(() -> agregador.consultarHistorico(eventoId, null, null).size() == 2);

    List<MetricaJanela> historico = agregador.consultarHistorico(eventoId, null, null);
    assertThat(historico.get(0).janelaInicio()).isEqualTo(Instant.parse("2026-12-01T15:02:00Z"));
    assertThat(historico.get(0).visitas()).isEqualTo(1);
    assertThat(historico.get(0).pedidosPagos()).isZero();

    assertThat(historico.get(1).janelaInicio()).isEqualTo(Instant.parse("2026-12-01T15:05:00Z"));
    assertThat(historico.get(1).visitas()).isZero();
    assertThat(historico.get(1).pedidosPagos()).isEqualTo(1);
    assertThat(historico.get(1).receita()).isEqualByComparingTo("180.00");
  }

  @Test
  void organizadorWebSocketReceivesLiveMetricUpdateAfterCommit() throws Exception {
    UUID orgId = UUID.randomUUID();
    UUID eventoId = UUID.randomUUID();
    UUID setorId = UUID.randomUUID();
    send(
        "inventario.eventos",
        eventoId.toString(),
        eventPublishedJson(
            UUID.randomUUID(), eventoId, orgId, setorId, 100, UUID.randomUUID(), 50));
    awaitCondition(
        () ->
            service
                .getBean(br.pucrs.eventflow.telemetria.application.PainelOrganizadorService.class)
                .pertenceAoOrganizador(eventoId, orgId));

    String port = service.getEnvironment().getProperty("local.server.port");
    String token = signToken(orgId, List.of("ORGANIZADOR"));
    BlockingQueue<String> received = new LinkedBlockingQueue<>();

    WebSocket ws =
        HttpClient.newHttpClient()
            .newWebSocketBuilder()
            .header("Authorization", "Bearer " + token)
            .buildAsync(
                URI.create(
                    "ws://localhost:"
                        + port
                        + "/api/telemetria/organizador/eventos/"
                        + eventoId
                        + "/ws"),
                new WebSocket.Listener() {
                  private final StringBuilder buffer = new StringBuilder();

                  @Override
                  public CompletionStage<?> onText(
                      WebSocket webSocket, CharSequence data, boolean last) {
                    buffer.append(data);
                    if (last) {
                      received.add(buffer.toString());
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
          eventoId.toString(),
          orderPaidJson(UUID.randomUUID(), eventoId, setorId, "300.00", 1, "2026-12-01T17:00:05Z"));

      String rawMessage = received.poll(20, TimeUnit.SECONDS);
      assertThat(rawMessage).isNotNull();
      JsonNode node = json.readTree(rawMessage);
      assertThat(node.path("eventoId").asString()).isEqualTo(eventoId.toString());
      assertThat(node.path("janela").path("pedidosPagos").asInt()).isEqualTo(1);
      assertThat(node.path("acumulado").path("receita").decimalValue())
          .isEqualByComparingTo("300.00");
    } finally {
      ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
    }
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

  private static void send(String topic, String key, String value) throws Exception {
    producer.send(new ProducerRecord<>(topic, key, value)).get(10, TimeUnit.SECONDS);
  }

  private static String eventPublishedJson(
      UUID eventId, UUID eventoId, UUID setor1, int cap1, UUID setor2, int cap2) {
    return eventPublishedJson(eventId, eventoId, UUID.randomUUID(), setor1, cap1, setor2, cap2);
  }

  private static String eventPublishedJson(
      UUID eventId, UUID eventoId, UUID orgId, UUID setor1, int cap1, UUID setor2, int cap2) {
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
            "nome": "Mega Show",
            "dataHora": "2027-01-15T22:00:00Z",
            "local": "Arena",
            "setores": [
              {"setorId": "%s", "nome": "Pista", "tipo": "PISTA", "capacidade": %d},
              {"setorId": "%s", "nome": "VIP", "tipo": "NUMERADO", "capacidade": %d}
            ]
          }
        }
        """
            .formatted(eventId, eventoId, eventoId, orgId, setor1, cap1, setor2, cap2);
    return body;
  }

  private static String navigationJson(
      UUID eventId, UUID eventoId, String sessaoId, String tipo, UUID setorId, String ocorridoEm) {
    String setorField = setorId == null ? "null" : "\"" + setorId + "\"";
    String body =
        """
        {
          "eventId": "%s",
          "eventType": "navigation.recorded",
          "schemaVersion": 1,
          "timestamp": "%s",
          "source": "telemetria",
          "aggregateId": "%s",
          "payload": {
            "eventoId": "%s",
            "sessaoId": "%s",
            "clienteId": null,
            "tipo": "%s",
            "setorId": %s,
            "ocorridoEm": "%s"
          }
        }
        """
            .formatted(
                eventId, ocorridoEm, eventoId, eventoId, sessaoId, tipo, setorField, ocorridoEm);
    return body;
  }

  private static String reservationJson(
      UUID eventId,
      UUID eventoId,
      UUID setorId,
      String eventType,
      String estado,
      String criadaEm,
      String encerradaEm) {
    UUID resId = UUID.randomUUID();
    String encerradaField = encerradaEm == null ? "null" : "\"" + encerradaEm + "\"";
    String body =
        """
        {
          "eventId": "%s",
          "eventType": "%s",
          "schemaVersion": 1,
          "timestamp": "%s",
          "source": "inventario",
          "aggregateId": "%s",
          "payload": {
            "reservaId": "%s",
            "eventoId": "%s",
            "clienteId": "%s",
            "estado": "%s",
            "criadaEm": "%s",
            "expiraEm": "%s",
            "encerradaEm": %s,
            "itens": [
              {"setorId": "%s", "loteId": "%s", "assentoId": null, "precoUnitario": 100.00}
            ]
          }
        }
        """
            .formatted(
                eventId,
                eventType,
                criadaEm,
                resId,
                resId,
                eventoId,
                UUID.randomUUID(),
                estado,
                criadaEm,
                criadaEm,
                encerradaField,
                setorId,
                UUID.randomUUID());
    return body;
  }

  private static String orderPaidJson(
      UUID eventId, UUID eventoId, UUID setorId, String valorTotal, int qty, String pagoEm) {
    UUID pedidoId = UUID.randomUUID();
    StringBuilder items = new StringBuilder();
    for (int i = 0; i < qty; i++) {
      if (i > 0) {
        items.append(',');
      }
      items.append(
          """
          {
            "itemPedidoId": "%s",
            "setorId": "%s",
            "setorNome": "Pista",
            "assentoId": null,
            "assentoRotulo": null,
            "precoUnitario": 125.00
          }
          """
              .formatted(UUID.randomUUID(), setorId));
    }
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
            "itens": [%s]
          }
        }
        """
            .formatted(
                eventId,
                pagoEm,
                pedidoId,
                pedidoId,
                UUID.randomUUID(),
                eventoId,
                UUID.randomUUID(),
                valorTotal,
                pagoEm,
                items);
    return body;
  }

  private static String ticketIssuedJson(
      UUID eventId, UUID eventoId, UUID setorId, int qty, String emitidoEm) {
    UUID pedidoId = UUID.randomUUID();
    StringBuilder tickets = new StringBuilder();
    for (int i = 0; i < qty; i++) {
      if (i > 0) {
        tickets.append(',');
      }
      tickets.append(
          """
          {
            "ingressoId": "%s",
            "itemPedidoId": "%s",
            "setorId": "%s",
            "assentoId": null,
            "codigo": "EF-%d"
          }
          """
              .formatted(UUID.randomUUID(), UUID.randomUUID(), setorId, i));
    }
    String body =
        """
        {
          "eventId": "%s",
          "eventType": "ticket.issued",
          "schemaVersion": 1,
          "timestamp": "%s",
          "source": "emissao",
          "aggregateId": "%s",
          "payload": {
            "pedidoId": "%s",
            "eventoId": "%s",
            "clienteId": "%s",
            "emitidoEm": "%s",
            "ingressos": [%s]
          }
        }
        """
            .formatted(
                eventId,
                emitidoEm,
                pedidoId,
                pedidoId,
                eventoId,
                UUID.randomUUID(),
                emitidoEm,
                tickets);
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
