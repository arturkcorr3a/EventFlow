package br.pucrs.eventflow.emissao;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.emissao.application.EmailSender;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the notificacao-comprovante spec (US-36) with a real PostgreSQL, Kafka and Mailpit:
 * an order.paid issues the tickets, the ticket.issued registers the receipt and the worker sends it
 * to Mailpit with the PDFs; repeated and republished messages, failures of the e-mail server and
 * invalid messages.
 *
 * <p>The e-mail sender of the service is wrapped by {@link FlakyEmailSender}, which fails the next
 * N sends on demand, instead of depending on network timeouts (design D8). The worker runs every
 * 100 ms, the first retry waits 200 ms and a receipt is given up after 3 attempts.
 */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class NotificacaoComprovanteIT {

  static final String ORDERS = "checkout.pedidos";
  static final String TICKETS = "emissao.ingressos";
  static final String TICKETS_DLT = "emissao.ingressos.DLT";
  static final int MAX_TENTATIVAS = 3;

  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));
  static final GenericContainer<?> MAILPIT =
      new GenericContainer<>(DockerImageName.parse("axllent/mailpit:v1.33"))
          .withExposedPorts(1025, 8025)
          .waitingFor(Wait.forHttp("/readyz").forPort(8025));
  static final JsonMapper JSON = JsonMapper.builder().build();
  static final HttpClient HTTP = HttpClient.newHttpClient();
  static final FlakyEmailSender EMAIL_FAILURES = new FlakyEmailSender();

  static final Path PDF_DIRECTORY;
  static final ConfigurableApplicationContext SERVICE;
  static final JdbcClient JDBC;
  static final KafkaProducer<String, String> PRODUCER;

  static {
    try {
      PG.start();
      KAFKA.start();
      MAILPIT.start();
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
                  "--SMTP_HOST=" + MAILPIT.getHost(),
                  "--SMTP_PORT=" + MAILPIT.getMappedPort(1025),
                  "--emissao.consumidor.backoff-inicial=100ms",
                  "--emissao.notificacao.intervalo=100ms",
                  "--emissao.notificacao.espera-inicial=200ms",
                  "--emissao.notificacao.max-tentativas=" + MAX_TENTATIVAS,
                  "--outbox.relay.interval-ms=200"));
      args.addAll(ServiceTestSettings.ticketArgs(ServiceTestSettings.TOKEN_SECRET, PDF_DIRECTORY));
      SERVICE =
          new SpringApplicationBuilder(EmissaoApplication.class, FlakyEmailConfig.class)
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
  void emailServerWorks() {
    EMAIL_FAILURES.failNext(0);
  }

  // ------------------------------------------------------------------- scenarios

  @Test
  void paidOrderGetsOneReceiptWithThePricesAndThePdfs() throws Exception {
    Order order = new Order();

    send(ORDERS, order.pedidoId, orderPaid(order, UUID.randomUUID()));

    await("receipt sent", () -> "ENVIADA".equals(estado(order.pedidoId)));
    assertThat(tentativas(order.pedidoId)).isEqualTo(1);
    JsonNode message = mail(order.email);
    assertThat(message.path("Subject").asString())
        .isEqualTo("Seus ingressos para Festival de Verão");
    String text = message.path("Text").asString();
    for (String code : codes(order.pedidoId)) {
      assertThat(text).contains(code);
    }
    assertThat(text)
        .contains("Fila C, assento 12")
        .contains("Pista — sem assento marcado")
        .contains("R$ 250,00")
        .contains("R$ 90,00")
        .contains("R$ 340,00");
    assertThat(message.path("HTML").asString()).contains("R$ 340,00");
    JsonNode attachments = message.path("Attachments");
    assertThat(attachments.size()).isEqualTo(2);
    for (int i = 0; i < 2; i++) {
      JsonNode attachment = attachments.get(i);
      assertThat(attachment.path("ContentType").asString()).isEqualTo("application/pdf");
      String code =
          attachment.path("FileName").asString().replace("ingresso-", "").replace(".pdf", "");
      byte[] sent = part(message.path("ID").asString(), attachment.path("PartID").asString());
      assertThat(sent).isEqualTo(Files.readAllBytes(PDF_DIRECTORY.resolve(pdfRef(code))));
    }
  }

  @Test
  void repeatedOrRepublishedTicketIssuedSendsNoSecondEmail() throws Exception {
    Order order = new Order();
    send(ORDERS, order.pedidoId, orderPaid(order, UUID.randomUUID()));
    await("receipt sent", () -> "ENVIADA".equals(estado(order.pedidoId)));
    String issued = read(TICKETS, order.pedidoId.toString()).value();
    String republished =
        issued.replaceFirst(
            "\"eventId\"\\s*:\\s*\"[^\"]+\"", "\"eventId\":\"" + UUID.randomUUID() + "\"");

    send(TICKETS, order.pedidoId, issued);
    awaitConsumed(send(TICKETS, order.pedidoId, republished));
    Thread.sleep(500);

    assertThat(count("SELECT count(*) FROM notificacao WHERE pedido_id = :id", order.pedidoId))
        .isEqualTo(1);
    assertThat(mails(order.email)).isEqualTo(1);
  }

  @Test
  void serverDownOnceIsRetriedAndRecorded() throws Exception {
    Order order = new Order();
    EMAIL_FAILURES.failNext(1);

    send(ORDERS, order.pedidoId, orderPaid(order, UUID.randomUUID()));

    await("receipt sent", () -> "ENVIADA".equals(estado(order.pedidoId)));
    assertThat(tentativas(order.pedidoId)).isEqualTo(2);
    assertThat(ultimoErro(order.pedidoId)).contains("connection refused (test)");
    assertThat(mails(order.email)).isEqualTo(1);
  }

  @Test
  void serverDownForGoodGivesUpWithoutAffectingThePurchase() throws Exception {
    Order order = new Order();
    EMAIL_FAILURES.failNext(Integer.MAX_VALUE);

    send(ORDERS, order.pedidoId, orderPaid(order, UUID.randomUUID()));

    await("receipt given up", () -> "FALHA".equals(estado(order.pedidoId)));
    assertThat(tentativas(order.pedidoId)).isEqualTo(MAX_TENTATIVAS);
    assertThat(ultimoErro(order.pedidoId)).isNotBlank();
    assertThat(count("SELECT count(*) FROM ingresso WHERE pedido_id = :id", order.pedidoId))
        .isEqualTo(2);
    assertThat(read(TICKETS, order.pedidoId.toString()).value()).contains("ticket.issued");
    assertThat(mails(order.email)).isZero();
    int failures = EMAIL_FAILURES.failed();
    Thread.sleep(800);
    assertThat(EMAIL_FAILURES.failed()).isEqualTo(failures);
  }

  @Test
  void ticketIssuedWithoutEmailGoesToTheDeadLetterTopic() throws Exception {
    UUID pedidoId = UUID.randomUUID();
    String withoutEmail =
        """
        {"eventId":"%s","eventType":"ticket.issued","schemaVersion":1,
         "timestamp":"2026-12-01T15:30:05Z","source":"emissao","aggregateId":"%s",
         "payload":{"pedidoId":"%s","clienteNome":"Maria Silva","clienteEmail":null,
                    "emitidoEm":"2026-12-01T15:30:05Z","ingressos":[]}}
        """
            .formatted(UUID.randomUUID(), pedidoId, pedidoId);

    awaitConsumed(send(TICKETS, pedidoId, withoutEmail));

    assertThat(read(TICKETS_DLT, pedidoId.toString()).value()).isEqualTo(withoutEmail);
    assertThat(count("SELECT count(*) FROM notificacao WHERE pedido_id = :id", pedidoId)).isZero();
  }

  // ------------------------------------------------------------------- messages

  /** An order of two items, one numbered seat and one standing place, with its own buyer. */
  static final class Order {
    final UUID pedidoId = UUID.randomUUID();
    final String email = "maria+" + pedidoId + "@example.com";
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
            "clienteEmail": "%s",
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
        UUID.randomUUID(),
        order.email,
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID());
  }

  // ------------------------------------------------------------------- database

  private static String estado(UUID pedidoId) {
    return JDBC.sql("SELECT estado FROM notificacao WHERE pedido_id = :id")
        .param("id", pedidoId)
        .query(String.class)
        .optional()
        .orElse(null);
  }

  private static int tentativas(UUID pedidoId) {
    return JDBC.sql("SELECT tentativas FROM notificacao WHERE pedido_id = :id")
        .param("id", pedidoId)
        .query(Integer.class)
        .single();
  }

  private static String ultimoErro(UUID pedidoId) {
    return JDBC.sql("SELECT ultimo_erro FROM notificacao WHERE pedido_id = :id")
        .param("id", pedidoId)
        .query(String.class)
        .single();
  }

  private static List<String> codes(UUID pedidoId) {
    return JDBC.sql("SELECT codigo FROM ingresso WHERE pedido_id = :id")
        .param("id", pedidoId)
        .query(String.class)
        .list();
  }

  private static String pdfRef(String codigo) {
    return JDBC.sql("SELECT pdf_ref FROM ingresso WHERE codigo = :codigo")
        .param("codigo", codigo)
        .query(String.class)
        .single();
  }

  private static long count(String sql, UUID id) {
    return JDBC.sql(sql).param("id", id).query(Long.class).single();
  }

  // ------------------------------------------------------------------- mailpit

  /** The only message sent to {@code to}, with its bodies and attachments. */
  private static JsonNode mail(String to) throws Exception {
    JsonNode found = search(to);
    assertThat(found.path("messages").size()).isEqualTo(1);
    String id = found.path("messages").get(0).path("ID").asString();
    return JSON.readTree(get("/api/v1/message/" + id).body());
  }

  private static int mails(String to) throws Exception {
    return search(to).path("messages").size();
  }

  private static JsonNode search(String to) throws Exception {
    String query = java.net.URLEncoder.encode("to:\"" + to + "\"", "UTF-8");
    return JSON.readTree(get("/api/v1/search?query=" + query).body());
  }

  private static byte[] part(String messageId, String partId) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(
                URI.create(mailpit() + "/api/v1/message/" + messageId + "/part/" + partId))
            .build();
    return HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray()).body();
  }

  private static HttpResponse<String> get(String path) throws Exception {
    return HTTP.send(
        HttpRequest.newBuilder(URI.create(mailpit() + path)).build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private static String mailpit() {
    return "http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025);
  }

  // ------------------------------------------------------------------- kafka

  private static RecordMetadata send(String topic, UUID key, String value) throws Exception {
    return PRODUCER.send(new ProducerRecord<>(topic, key.toString(), value)).get();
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

  /** Reads {@code topic} from the beginning until the first message with {@code key}. */
  private static ConsumerRecord<String, String> read(String topic, String key) {
    Properties config = new Properties();
    config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
    config.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
    config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    config.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    config.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
      consumer.subscribe(List.of(topic));
      Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
      while (Instant.now().isBefore(deadline)) {
        for (ConsumerRecord<String, String> message : consumer.poll(Duration.ofMillis(500))) {
          if (key.equals(message.key())) {
            return message;
          }
        }
      }
    }
    throw new AssertionError("no message with key " + key + " in " + topic);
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
                  new NewTopic(ORDERS + ".DLT", 6, (short) 1),
                  new NewTopic(TICKETS, 3, (short) 1),
                  new NewTopic(TICKETS_DLT, 3, (short) 1)))
          .all()
          .get();
    }
  }

  // ------------------------------------------------------------------- flaky e-mail

  /** Registers the wrapper around the e-mail sender of the service (design D8). */
  static class FlakyEmailConfig {

    @Bean
    static BeanPostProcessor flakyEmailSender() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
          if (bean instanceof EmailSender sender) {
            EMAIL_FAILURES.wrap(sender);
            return EMAIL_FAILURES;
          }
          return bean;
        }
      };
    }
  }

  /** An e-mail sender that fails the next N sends, as a server that is down, and counts them. */
  static final class FlakyEmailSender implements EmailSender {

    private final AtomicInteger failuresLeft = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();
    private volatile EmailSender delegate;

    void wrap(EmailSender sender) {
      this.delegate = sender;
    }

    void failNext(int sends) {
      failuresLeft.set(sends);
      failed.set(0);
    }

    int failed() {
      return failed.get();
    }

    @Override
    public void enviar(Email email) {
      if (failuresLeft.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
        failed.incrementAndGet();
        throw new IllegalStateException("connection refused (test)");
      }
      delegate.enviar(email);
    }
  }
}
