package br.pucrs.eventflow.emissao;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.emissao.application.PdfStorage;
import br.pucrs.eventflow.emissao.application.TicketTokenSigner;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the emissao-ingressos spec (US-34) with a real PostgreSQL and Kafka: the service
 * consumes order.paid, issues the tickets with their PDFs and publishes ticket.issued; repeated,
 * republished, ignored and invalid messages; transient failures, retries and the dead letter topic.
 *
 * <p>The PDF storage of the service is wrapped by {@link FlakyPdfStorage}, which fails the next N
 * writes on demand, and the first retry waits 100 ms instead of 1 s (design D8).
 */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class EmissaoIngressosIT {

  static final String ORDERS = "checkout.pedidos";
  static final String ORDERS_DLT = "checkout.pedidos.DLT";
  static final String TICKETS = "emissao.ingressos";

  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));
  static final JsonMapper JSON = JsonMapper.builder().build();
  static final FlakyPdfStorage STORAGE_FAILURES = new FlakyPdfStorage();

  static final Path PDF_DIRECTORY;
  static final ConfigurableApplicationContext SERVICE;
  static final JdbcClient JDBC;
  static final KafkaProducer<String, String> PRODUCER;

  static {
    try {
      PG.start();
      KAFKA.start();
      createTopics();
      PDF_DIRECTORY = ServiceTestSettings.newPdfDirectory();
      List<String> args =
          new ArrayList<>(
              List.of(
                  "--DB_URL=" + PG.getJdbcUrl(),
                  "--DB_USER=" + PG.getUsername(),
                  "--DB_PASSWORD=" + PG.getPassword(),
                  "--PORT=0",
                  "--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
                  "--KEYCLOAK_JWK_SET_URI=http://localhost:1/certs",
                  "--KAFKA_BOOTSTRAP_SERVERS=" + KAFKA.getBootstrapServers(),
                  "--SMTP_HOST=localhost",
                  "--SMTP_PORT=1",
                  "--emissao.notificacao.envio.enabled=false",
                  "--emissao.consumidor.backoff-inicial=100ms",
                  "--outbox.relay.interval-ms=200"));
      args.addAll(ServiceTestSettings.ticketArgs(ServiceTestSettings.TOKEN_SECRET, PDF_DIRECTORY));
      SERVICE =
          new SpringApplicationBuilder(EmissaoApplication.class, FlakyStorageConfig.class)
              .run(args.toArray(String[]::new));
      JDBC = SERVICE.getBean(JdbcClient.class);
      Properties producer = new Properties();
      producer.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
      producer.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
      producer.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
      PRODUCER = new KafkaProducer<>(producer);
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  @AfterAll
  static void stop() {
    PRODUCER.close();
    SERVICE.close();
  }

  @BeforeEach
  void storageWorks() {
    STORAGE_FAILURES.failNext(0);
  }

  // ------------------------------------------------------------------- scenarios

  @Test
  void paidOrderWithSeatAndStandingPlaceIssuesTicketsAndTicketIssued() throws Exception {
    Order order = new Order();

    send(order.pedidoId, orderPaid(order, UUID.randomUUID()));

    await("2 tickets of the order", () -> tickets(order.pedidoId) == 2);
    List<Map<String, Object>> rows =
        JDBC.sql(
                """
                SELECT id, item_pedido_id, assento_id, assento_rotulo, codigo, qr_token, pdf_ref,
                       estado, titular_nome, preco_unitario
                FROM ingresso WHERE pedido_id = :pedido ORDER BY assento_id NULLS LAST
                """)
            .param("pedido", order.pedidoId)
            .query()
            .listOfRows();
    assertThat(rows.get(0).get("assento_id")).isEqualTo(order.assentoId);
    assertThat(rows.get(0).get("assento_rotulo")).isEqualTo("Fila C, assento 12");
    assertThat(rows.get(1).get("assento_id")).isNull();
    assertThat((java.math.BigDecimal) rows.get(0).get("preco_unitario"))
        .isEqualByComparingTo("250.00");
    assertThat((java.math.BigDecimal) rows.get(1).get("preco_unitario"))
        .isEqualByComparingTo("90.00");
    TicketTokenSigner signer = SERVICE.getBean(TicketTokenSigner.class);
    for (Map<String, Object> row : rows) {
      assertThat(row.get("estado")).isEqualTo("EMITIDO");
      assertThat(row.get("titular_nome")).isEqualTo("Maria Silva");
      assertThat(signer.verify((String) row.get("qr_token"))).isPresent();
      assertThat(PDF_DIRECTORY.resolve((String) row.get("pdf_ref"))).exists();
    }
    assertThat(rows.get(0).get("codigo")).isNotEqualTo(rows.get(1).get("codigo"));

    ConsumerRecord<String, String> issued = read(TICKETS, order.pedidoId.toString());
    JsonNode envelope = JSON.readTree(issued.value());
    assertThat(envelope.path("eventType").asString()).isEqualTo("ticket.issued");
    assertThat(envelope.path("source").asString()).isEqualTo("emissao");
    assertThat(envelope.path("aggregateId").asString()).isEqualTo(order.pedidoId.toString());
    JsonNode payload = envelope.path("payload");
    assertThat(payload.path("clienteEmail").asString()).isEqualTo("maria@example.com");
    assertThat(payload.path("valorTotal").decimalValue()).isEqualByComparingTo("340.00");
    assertThat(payload.path("ingressos").size()).isEqualTo(2);
    List<String> codes = new ArrayList<>();
    for (int i = 0; i < 2; i++) {
      codes.add(payload.path("ingressos").get(i).path("codigo").asString());
    }
    assertThat(codes)
        .containsExactlyInAnyOrder(
            (String) rows.get(0).get("codigo"), (String) rows.get(1).get("codigo"));
  }

  @Test
  void sameMessageTwiceDoesNotDuplicate() throws Exception {
    Order order = new Order();
    String message = orderPaid(order, UUID.randomUUID());

    send(order.pedidoId, message);
    awaitConsumed(send(order.pedidoId, message));

    assertThat(tickets(order.pedidoId)).isEqualTo(2);
    assertThat(outboxRows(order.pedidoId)).isEqualTo(1);
  }

  @Test
  void orderRepublishedWithAnotherEventIdDoesNotDuplicate() throws Exception {
    Order order = new Order();

    send(order.pedidoId, orderPaid(order, UUID.randomUUID()));
    awaitConsumed(send(order.pedidoId, orderPaid(order, UUID.randomUUID())));

    assertThat(tickets(order.pedidoId)).isEqualTo(2);
    assertThat(outboxRows(order.pedidoId)).isEqualTo(1);
  }

  @Test
  void otherEventTypeIsIgnored() throws Exception {
    Order order = new Order();
    String statusChanged =
        orderPaid(order, UUID.randomUUID()).replace("\"order.paid\"", "\"order.status-changed\"");

    awaitConsumed(send(order.pedidoId, statusChanged));

    assertThat(tickets(order.pedidoId)).isZero();
    assertThat(outboxRows(order.pedidoId)).isZero();
  }

  @Test
  void invalidMessagesGoToTheDeadLetterTopicAndTheNextOneIsProcessed() throws Exception {
    Order order = new Order();
    String withoutItems =
        orderPaid(order, UUID.randomUUID()).replaceAll("(?s)\"itens\": \\[.*\\]", "\"itens\": []");

    send(order.pedidoId, "not json");
    send(order.pedidoId, withoutItems);
    awaitConsumed(send(order.pedidoId, orderPaid(order, UUID.randomUUID())));

    List<ConsumerRecord<String, String>> dead = readAll(ORDERS_DLT, order.pedidoId.toString(), 2);
    assertThat(dead).extracting(ConsumerRecord::value).contains("not json", withoutItems);
    assertThat(tickets(order.pedidoId)).isEqualTo(2);
  }

  @Test
  void transientFailureThatPassesIssuesOnce() throws Exception {
    Order order = new Order();
    STORAGE_FAILURES.failNext(1);

    awaitConsumed(send(order.pedidoId, orderPaid(order, UUID.randomUUID())));

    assertThat(tickets(order.pedidoId)).isEqualTo(2);
    assertThat(outboxRows(order.pedidoId)).isEqualTo(1);
    assertThat(STORAGE_FAILURES.failed()).isEqualTo(1);
  }

  @Test
  void persistentFailureGoesToTheDeadLetterTopicAfterFourAttempts() throws Exception {
    Order order = new Order();
    STORAGE_FAILURES.failNext(Integer.MAX_VALUE);
    UUID eventId = UUID.randomUUID();
    String message = orderPaid(order, eventId);

    awaitConsumed(send(order.pedidoId, message));

    // Each attempt fails at the first item, so each failed write is one attempt.
    assertThat(STORAGE_FAILURES.failed()).isEqualTo(4);
    ConsumerRecord<String, String> dead = read(ORDERS_DLT, order.pedidoId.toString());
    assertThat(dead.value()).isEqualTo(message);
    assertThat(dead.headers().lastHeader("kafka_dlt-original-topic")).isNotNull();
    assertThat(dead.headers().lastHeader("kafka_dlt-exception-fqcn")).isNotNull();
    assertThat(tickets(order.pedidoId)).isZero();
    assertThat(outboxRows(order.pedidoId)).isZero();
    assertThat(processed(eventId)).isZero();
  }

  @Test
  void seatThatAlreadyHasATicketGoesToTheDeadLetterTopic() throws Exception {
    Order first = new Order();
    awaitConsumed(send(first.pedidoId, orderPaid(first, UUID.randomUUID())));
    Order second = new Order(first.eventoId, first.assentoId);

    awaitConsumed(send(second.pedidoId, orderPaid(second, UUID.randomUUID())));

    assertThat(read(ORDERS_DLT, second.pedidoId.toString()).value()).contains("order.paid");
    assertThat(tickets(second.pedidoId)).isZero();
    assertThat(tickets(first.pedidoId)).isEqualTo(2);
  }

  // ------------------------------------------------------------------- messages

  /** An order of two items: one numbered seat and one standing place. */
  static final class Order {
    final UUID pedidoId = UUID.randomUUID();
    final UUID eventoId;
    final UUID assentoId;

    Order() {
      this(UUID.randomUUID(), UUID.randomUUID());
    }

    Order(UUID eventoId, UUID assentoId) {
      this.eventoId = eventoId;
      this.assentoId = assentoId;
    }
  }

  /** An order.paid in the format of docs/estrutura-mensageria-kafka.md, sections 4 and 5.4. */
  static String orderPaid(Order order, UUID eventId) {
    String template =
        """
        {
          "eventId": "%s",
          "eventType": "order.paid",
          "schemaVersion": 1,
          "timestamp": "2026-12-01T15:30:00Z",
          "source": "checkout",
          "aggregateId": "%s",
          "payload": {
            "pedidoId": "%s",
            "reservaId": "%s",
            "eventoId": "%s",
            "eventoNome": "Festival de Verão",
            "eventoDataHora": "2027-01-15T22:00:00Z",
            "eventoLocal": "Arena Porto Alegre",
            "clienteId": "5c6d7e8f-9a0b-4c1d-8e2f-3a4b5c6d7e8f",
            "clienteNome": "Maria Silva",
            "clienteEmail": "maria@example.com",
            "valorTotal": 340.00,
            "pagoEm": "2026-12-01T15:30:00Z",
            "itens": [
              {
                "itemPedidoId": "%s",
                "setorId": "%s",
                "setorNome": "Cadeira Inferior",
                "assentoId": "%s",
                "assentoRotulo": "Fila C, assento 12",
                "precoUnitario": 250.00
              },
              {
                "itemPedidoId": "%s",
                "setorId": "%s",
                "setorNome": "Pista",
                "assentoId": null,
                "assentoRotulo": null,
                "precoUnitario": 90.00
              }
            ]
          }
        }
        """;
    return template.formatted(
        eventId,
        order.pedidoId,
        order.pedidoId,
        UUID.randomUUID(),
        order.eventoId,
        UUID.nameUUIDFromBytes((order.pedidoId + "/1").getBytes()),
        UUID.randomUUID(),
        order.assentoId,
        UUID.nameUUIDFromBytes((order.pedidoId + "/2").getBytes()),
        UUID.randomUUID());
  }

  // ------------------------------------------------------------------- helpers

  private static RecordMetadata send(UUID key, String value) throws Exception {
    return PRODUCER.send(new ProducerRecord<>(ORDERS, key.toString(), value)).get();
  }

  /** Waits until the group of the service committed the offset after {@code sent}. */
  private static void awaitConsumed(RecordMetadata sent) throws Exception {
    TopicPartition partition = new TopicPartition(sent.topic(), sent.partition());
    try (Admin admin = admin()) {
      await(
          "offset " + sent.offset() + " of " + partition + " consumed",
          () -> {
            try {
              Map<TopicPartition, OffsetAndMetadata> offsets =
                  admin.listConsumerGroupOffsets("emissao").partitionsToOffsetAndMetadata().get();
              OffsetAndMetadata committed = offsets.get(partition);
              return committed != null && committed.offset() > sent.offset();
            } catch (Exception e) {
              return false;
            }
          });
    }
  }

  private static long tickets(UUID pedidoId) {
    return count("SELECT count(*) FROM ingresso WHERE pedido_id = :id", pedidoId);
  }

  private static long outboxRows(UUID pedidoId) {
    return count(
        "SELECT count(*) FROM outbox WHERE agregado_id = :id AND tipo_evento = 'ticket.issued'",
        pedidoId);
  }

  private static long processed(UUID eventId) {
    return JDBC.sql("SELECT count(*) FROM evento_processado WHERE evento_id = :id")
        .param("id", eventId.toString())
        .query(Long.class)
        .single();
  }

  private static long count(String sql, UUID id) {
    return JDBC.sql(sql).param("id", id).query(Long.class).single();
  }

  private static ConsumerRecord<String, String> read(String topic, String key) {
    return readAll(topic, key, 1).get(0);
  }

  /** Reads {@code topic} from the beginning until {@code count} messages with {@code key}. */
  private static List<ConsumerRecord<String, String>> readAll(String topic, String key, int count) {
    Properties config = new Properties();
    config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
    config.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
    config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    List<ConsumerRecord<String, String>> found = new ArrayList<>();
    try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
      consumer.subscribe(List.of(topic));
      Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
      while (found.size() < count && Instant.now().isBefore(deadline)) {
        for (ConsumerRecord<String, String> message : consumer.poll(Duration.ofMillis(500))) {
          if (key.equals(message.key())) {
            found.add(message);
          }
        }
      }
    }
    if (found.size() < count) {
      throw new AssertionError(
          "expected " + count + " messages with key " + key + " in " + topic + ", got " + found);
    }
    return found;
  }

  private static void await(String what, BooleanSupplier condition) {
    Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
    while (!condition.getAsBoolean()) {
      if (Instant.now().isAfter(deadline)) {
        throw new AssertionError("timed out waiting for " + what);
      }
      try {
        Thread.sleep(100);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new AssertionError(e);
      }
    }
  }

  private static Admin admin() {
    return Admin.create(
        Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
  }

  private static void createTopics() throws Exception {
    try (Admin admin = admin()) {
      admin
          .createTopics(
              List.of(
                  new NewTopic(ORDERS, 6, (short) 1),
                  new NewTopic(ORDERS_DLT, 6, (short) 1),
                  new NewTopic(TICKETS, 3, (short) 1)))
          .all()
          .get();
    }
  }

  // ------------------------------------------------------------------- flaky storage

  /** Registers the wrapper around the PDF storage of the service (design D8). */
  static class FlakyStorageConfig {

    @Bean
    static BeanPostProcessor flakyPdfStorage() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
          if (bean instanceof PdfStorage storage) {
            STORAGE_FAILURES.wrap(storage);
            return STORAGE_FAILURES;
          }
          return bean;
        }
      };
    }
  }

  /** A PDF storage that fails the next N writes and counts the failures. */
  static final class FlakyPdfStorage implements PdfStorage {

    private final AtomicInteger failuresLeft = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();
    private volatile PdfStorage delegate;

    void wrap(PdfStorage storage) {
      this.delegate = storage;
    }

    void failNext(int writes) {
      failuresLeft.set(writes);
      failed.set(0);
    }

    int failed() {
      return failed.get();
    }

    @Override
    public boolean exists(String pdfRef) {
      return delegate.exists(pdfRef);
    }

    @Override
    public boolean storeIfAbsent(String pdfRef, byte[] pdf) {
      if (failuresLeft.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
        failed.incrementAndGet();
        throw new UncheckedIOException(new IOException("disk full (test)"));
      }
      return delegate.storeIfAbsent(pdfRef, pdf);
    }

    @Override
    public byte[] read(String pdfRef) {
      return delegate.read(pdfRef);
    }
  }
}
