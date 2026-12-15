package br.pucrs.eventflow.checkout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.checkout.application.NovaMensagem;
import br.pucrs.eventflow.checkout.application.OutboxRelayLock;
import br.pucrs.eventflow.checkout.application.OutboxRelayService;
import br.pucrs.eventflow.checkout.application.OutboxRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Scenarios of the outbox-checkout spec that need a real PostgreSQL and a real Kafka (US-31). */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class OutboxRelayIT {

  private static final String TOPIC = "checkout.pedidos";
  private static final String PEDIDO = "PEDIDO";
  private static final String STATUS_CHANGED = "order.status-changed";

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  private final List<ConfigurableApplicationContext> contexts = new ArrayList<>();
  private final JsonMapper json = JsonMapper.builder().build();

  /** Same partition count as infra/kafka/create-topics.sh, so that order is checked per key. */
  @BeforeAll
  static void createTopic() throws Exception {
    try (Admin admin =
        Admin.create(
            Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
      admin.createTopics(List.of(new NewTopic(TOPIC, 6, (short) 1))).all().get();
    }
  }

  @BeforeEach
  void cleanOutbox() {
    JdbcClient jdbc = start(KAFKA.getBootstrapServers()).getBean(JdbcClient.class);
    jdbc.sql("DELETE FROM outbox").update();
    // Stands in for the state of an aggregate until the order tables exist (design D6).
    jdbc.sql("CREATE TABLE IF NOT EXISTS test_state (id uuid PRIMARY KEY, estado text NOT NULL)")
        .update();
  }

  @AfterEach
  void stop() {
    contexts.forEach(ConfigurableApplicationContext::close);
  }

  // Requirement: Evento gravado na mesma transação do estado

  @Test
  void committedTransactionKeepsStateAndOutboxRow() {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    UUID pedido = UUID.randomUUID();

    tx(ctx)
        .executeWithoutResult(
            s -> {
              changeState(ctx, pedido, "RESERVADO");
              outbox(ctx).registrar(statusChanged(pedido), Instant.now());
            });

    assertThat(stateCount(ctx, pedido)).isEqualTo(1);
    Map<String, Object> row =
        jdbc(ctx)
            .sql(
                "SELECT agregado_tipo, tipo_evento, payload->>'estadoDestino' AS destino,"
                    + " sequencia, publicado_em FROM outbox WHERE agregado_id = :id")
            .param("id", pedido)
            .query()
            .singleRow();
    assertThat(row.get("agregado_tipo")).isEqualTo(PEDIDO);
    assertThat(row.get("tipo_evento")).isEqualTo(STATUS_CHANGED);
    assertThat(row.get("destino")).isEqualTo("RESERVADO");
    assertThat(row.get("sequencia")).isNotNull();
    assertThat(row.get("publicado_em")).isNull();
  }

  @Test
  void rolledBackTransactionLeavesNeitherStateNorRow() {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    UUID pedido = UUID.randomUUID();

    assertThatThrownBy(
            () ->
                tx(ctx)
                    .executeWithoutResult(
                        s -> {
                          changeState(ctx, pedido, "RESERVADO");
                          outbox(ctx).registrar(statusChanged(pedido), Instant.now());
                          throw new IllegalStateException("business rule failed");
                        }))
        .isInstanceOf(IllegalStateException.class);

    assertThat(stateCount(ctx, pedido)).isZero();
    assertThat(rowCount(ctx, pedido)).isZero();
  }

  @Test
  void rowOfAnOpenTransactionIsNotPublished() throws Exception {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    UUID pedido = UUID.randomUUID();
    CountDownLatch written = new CountDownLatch(1);
    CountDownLatch relayRan = new CountDownLatch(1);

    CompletableFuture<Void> writer =
        CompletableFuture.runAsync(
            () ->
                tx(ctx)
                    .executeWithoutResult(
                        s -> {
                          changeState(ctx, pedido, "RESERVADO");
                          outbox(ctx).registrar(statusChanged(pedido), Instant.now());
                          written.countDown();
                          await(relayRan);
                        }));
    written.await();
    int whileOpen = relay(ctx).publicarPendentes();
    relayRan.countDown();
    writer.get();

    assertThat(whileOpen).isZero();
    assertThat(relay(ctx).publicarPendentes()).isEqualTo(1);
    assertThat(consume(1, keyIn(List.of(pedido)))).hasSize(1);
  }

  // Requirement: Publicação das linhas pendentes no Kafka

  @Test
  void pendingOrderRowIsPublishedWithTheEnvelope() {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    UUID pedido = UUID.randomUUID();
    outbox(ctx).registrar(statusChanged(pedido), Instant.parse("2026-12-01T12:00:00Z"));
    UUID id = rowId(ctx, pedido);

    assertThat(relay(ctx).publicarPendentes()).isEqualTo(1);

    ConsumerRecord<String, String> record = consume(1, keyIn(List.of(pedido))).getFirst();
    JsonNode envelope = json.readTree(record.value());
    assertThat(record.key()).isEqualTo(pedido.toString());
    assertThat(envelope.path("eventId").asString()).isEqualTo(id.toString());
    assertThat(envelope.path("eventType").asString()).isEqualTo(STATUS_CHANGED);
    assertThat(envelope.path("schemaVersion").asInt()).isEqualTo(1);
    assertThat(envelope.path("timestamp").asString()).isEqualTo("2026-12-01T12:00:00Z");
    assertThat(envelope.path("source").asString()).isEqualTo("checkout");
    assertThat(envelope.path("aggregateId").asString()).isEqualTo(pedido.toString());
    assertThat(envelope.path("payload").path("pedidoId").asString()).isEqualTo(pedido.toString());
    assertThat(envelope.path("payload").path("estadoDestino").asString()).isEqualTo("RESERVADO");
    assertThat(pending(ctx)).isZero();
  }

  @Test
  void workerPublishesWithoutAManualCall() throws Exception {
    ConfigurableApplicationContext ctx =
        start(KAFKA.getBootstrapServers(), true, "--outbox.relay.interval-ms=200");
    UUID pedido = UUID.randomUUID();

    outbox(ctx).registrar(statusChanged(pedido), Instant.now());

    long deadline = System.currentTimeMillis() + 15_000;
    while (pending(ctx) > 0 && System.currentTimeMillis() < deadline) {
      Thread.sleep(100);
    }
    assertThat(pending(ctx)).isZero();
    assertThat(consume(1, keyIn(List.of(pedido)))).hasSize(1);
  }

  @Test
  void rowWithoutTopicStaysPending() {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    UUID agregado = UUID.randomUUID();
    outbox(ctx)
        .registrar(new NovaMensagem("OUTRO", agregado, "other.event", Map.of()), Instant.now());

    assertThat(relay(ctx).publicarPendentes()).isZero();

    assertThat(pending(ctx)).isEqualTo(1);
  }

  @Test
  void nothingPendingPublishesNothing() {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());

    assertThat(relay(ctx).publicarPendentes()).isZero();
  }

  // Requirement: Ordem por agregado

  @Test
  void eachOrderArrivesInSequenceOrderOnOnePartition() {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    UUID a = UUID.randomUUID();
    UUID b = UUID.randomUUID();
    tx(ctx)
        .executeWithoutResult(
            s -> {
              for (int i = 0; i < 3; i++) {
                outbox(ctx).registrar(statusChanged(a), Instant.now());
                outbox(ctx).registrar(statusChanged(b), Instant.now());
              }
            });
    Map<String, List<String>> idsBySequence = idsBySequencePerAggregate(ctx);

    assertThat(relay(ctx).publicarPendentes()).isEqualTo(6);

    List<ConsumerRecord<String, String>> records = consume(6, keyIn(List.of(a, b)));
    Map<String, List<ConsumerRecord<String, String>>> byKey =
        records.stream().collect(Collectors.groupingBy(ConsumerRecord::key));
    for (UUID pedido : List.of(a, b)) {
      List<ConsumerRecord<String, String>> mine = byKey.get(pedido.toString());
      assertThat(mine.stream().map(r -> json.readTree(r.value()).path("eventId").asString()))
          .containsExactlyElementsOf(idsBySequence.get(pedido.toString()));
      assertThat(mine.stream().map(ConsumerRecord::partition).distinct()).hasSize(1);
    }
  }

  @Test
  void secondInstanceDoesNotPublishWhileTheFirstRunsItsCycle() throws Exception {
    ConfigurableApplicationContext first = start(KAFKA.getBootstrapServers());
    ConfigurableApplicationContext second = start(KAFKA.getBootstrapServers());
    UUID pedido = UUID.randomUUID();
    outbox(first).registrar(statusChanged(pedido), Instant.now());
    CountDownLatch locked = new CountDownLatch(1);
    CountDownLatch secondRan = new CountDownLatch(1);

    CompletableFuture<Boolean> firstCycle =
        CompletableFuture.supplyAsync(
            () ->
                tx(first)
                    .execute(
                        s -> {
                          boolean acquired = first.getBean(OutboxRelayLock.class).tryAcquire();
                          locked.countDown();
                          await(secondRan);
                          return acquired;
                        }));
    locked.await();
    int bySecond = relay(second).publicarPendentes();
    secondRan.countDown();

    assertThat(firstCycle.get()).isTrue();
    assertThat(bySecond).isZero();
    assertThat(pending(second)).isEqualTo(1);
    assertThat(relay(second).publicarPendentes()).isEqualTo(1);
  }

  // Requirement: Kafka fora do ar não perde evento

  @Test
  void brokerDownKeepsRowsPendingAndTheyArePublishedInOrderWhenItIsBack(CapturedOutput output) {
    ConfigurableApplicationContext down =
        start("localhost:1", false, "--spring.kafka.producer.properties.max.block.ms=1500");
    UUID pedido = UUID.randomUUID();
    for (int i = 0; i < 3; i++) {
      tx(down)
          .executeWithoutResult(s -> outbox(down).registrar(statusChanged(pedido), Instant.now()));
    }
    List<String> ids = idsBySequencePerAggregate(down).get(pedido.toString());

    int whileDown = relay(down).publicarPendentes();

    assertThat(whileDown).isZero();
    assertThat(pending(down)).isEqualTo(3);
    assertThat(output.getOut()).contains("not published, will retry");
    assertThat(down.isActive()).isTrue();

    ConfigurableApplicationContext back = start(KAFKA.getBootstrapServers());
    int afterwards = relay(back).publicarPendentes();

    assertThat(afterwards).isEqualTo(3);
    assertThat(pending(back)).isZero();
    assertThat(
            consume(3, keyIn(List.of(pedido))).stream()
                .map(r -> json.readTree(r.value()).path("eventId").asString()))
        .containsExactlyElementsOf(ids);
  }

  @Test
  void redeliveryKeepsTheSameEventId() {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    UUID pedido = UUID.randomUUID();
    outbox(ctx).registrar(statusChanged(pedido), Instant.now());
    UUID id = rowId(ctx, pedido);

    relay(ctx).publicarPendentes();
    // Simulates a crash after the broker confirmed but before the row was marked.
    jdbc(ctx).sql("UPDATE outbox SET publicado_em = NULL").update();
    relay(ctx).publicarPendentes();

    assertThat(
            consume(2, keyIn(List.of(pedido))).stream()
                .map(r -> json.readTree(r.value()).path("eventId").asString()))
        .containsExactly(id.toString(), id.toString());
  }

  // Requirement: Produtor confiável

  @Test
  void producerWaitsForAllReplicasAndIsIdempotent() {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());

    Map<String, Object> config = ctx.getBean(ProducerFactory.class).getConfigurationProperties();

    assertThat(String.valueOf(config.get(ProducerConfig.ACKS_CONFIG))).isEqualTo("all");
    assertThat(String.valueOf(config.get(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG)))
        .isEqualTo("true");
  }

  private static NovaMensagem statusChanged(UUID pedido) {
    return new NovaMensagem(
        PEDIDO,
        pedido,
        STATUS_CHANGED,
        Map.of(
            "pedidoId", pedido.toString(),
            "estadoOrigem", "CRIADO",
            "estadoDestino", "RESERVADO"));
  }

  private static void changeState(ConfigurableApplicationContext ctx, UUID id, String estado) {
    jdbc(ctx)
        .sql("INSERT INTO test_state (id, estado) VALUES (:id, :estado)")
        .param("id", id)
        .param("estado", estado)
        .update();
  }

  private static long stateCount(ConfigurableApplicationContext ctx, UUID id) {
    return jdbc(ctx)
        .sql("SELECT count(*) FROM test_state WHERE id = :id")
        .param("id", id)
        .query(Long.class)
        .single();
  }

  private static long rowCount(ConfigurableApplicationContext ctx, UUID agregado) {
    return jdbc(ctx)
        .sql("SELECT count(*) FROM outbox WHERE agregado_id = :id")
        .param("id", agregado)
        .query(Long.class)
        .single();
  }

  private static UUID rowId(ConfigurableApplicationContext ctx, UUID agregado) {
    return jdbc(ctx)
        .sql("SELECT id FROM outbox WHERE agregado_id = :id")
        .param("id", agregado)
        .query(UUID.class)
        .single();
  }

  private static Map<String, List<String>> idsBySequencePerAggregate(
      ConfigurableApplicationContext ctx) {
    return jdbc(ctx)
        .sql("SELECT agregado_id, id FROM outbox ORDER BY sequencia")
        .query((r, n) -> Map.entry(r.getString("agregado_id"), r.getString("id")))
        .list()
        .stream()
        .collect(
            Collectors.groupingBy(
                Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
  }

  private static long pending(ConfigurableApplicationContext ctx) {
    return jdbc(ctx)
        .sql("SELECT count(*) FROM outbox WHERE publicado_em IS NULL")
        .query(Long.class)
        .single();
  }

  private static JdbcClient jdbc(ConfigurableApplicationContext ctx) {
    return ctx.getBean(JdbcClient.class);
  }

  private static OutboxRepository outbox(ConfigurableApplicationContext ctx) {
    return ctx.getBean(OutboxRepository.class);
  }

  private static OutboxRelayService relay(ConfigurableApplicationContext ctx) {
    return ctx.getBean(OutboxRelayService.class);
  }

  private static TransactionTemplate tx(ConfigurableApplicationContext ctx) {
    return new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static Predicate<ConsumerRecord<String, String>> keyIn(List<UUID> aggregates) {
    List<String> keys = aggregates.stream().map(UUID::toString).toList();
    return r -> keys.contains(r.key());
  }

  /** Reads the topic from the start until {@code expected} wanted records arrived or 30 s. */
  private static List<ConsumerRecord<String, String>> consume(
      int expected, Predicate<ConsumerRecord<String, String>> wanted) {
    List<ConsumerRecord<String, String>> records = new ArrayList<>();
    try (KafkaConsumer<String, String> consumer =
        new KafkaConsumer<>(
            Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer())) {
      consumer.subscribe(List.of(TOPIC));
      long deadline = System.currentTimeMillis() + 30_000;
      while (records.size() < expected && System.currentTimeMillis() < deadline) {
        consumer
            .poll(Duration.ofMillis(500))
            .forEach(
                r -> {
                  if (wanted.test(r)) {
                    records.add(r);
                  }
                });
      }
    }
    return records;
  }

  private ConfigurableApplicationContext start(String bootstrap) {
    return start(bootstrap, false);
  }

  /** A service instance; with the relay off, the test calls the relay by hand. */
  private ConfigurableApplicationContext start(
      String bootstrap, boolean relayEnabled, String... extra) {
    List<String> args =
        new ArrayList<>(
            List.of(
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
                "--KEYCLOAK_JWK_SET_URI=http://localhost:1/certs",
                "--KAFKA_BOOTSTRAP_SERVERS=" + bootstrap,
                "--PAGAMENTO_WEBHOOK_SECRET=segredo-de-teste-com-mais-de-32-bytes",
                "--outbox.relay.enabled=" + relayEnabled));
    args.addAll(List.of(extra));
    ConfigurableApplicationContext ctx =
        new SpringApplicationBuilder(CheckoutApplication.class).run(args.toArray(String[]::new));
    contexts.add(ctx);
    return ctx;
  }
}
