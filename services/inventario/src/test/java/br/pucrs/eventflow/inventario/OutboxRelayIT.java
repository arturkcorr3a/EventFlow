package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.inventario.application.MensagemOutbox;
import br.pucrs.eventflow.inventario.application.NovaMensagem;
import br.pucrs.eventflow.inventario.application.OutboxRelayService;
import br.pucrs.eventflow.inventario.application.OutboxRepository;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

/** Scenarios of outbox-inventario that concern the relay: broker outage and several instances. */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class OutboxRelayIT {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  private final List<ConfigurableApplicationContext> contexts = new ArrayList<>();
  private final JsonMapper json = JsonMapper.builder().build();

  @BeforeEach
  void cleanOutbox() throws Exception {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    ctx.getBean(JdbcClient.class).sql("DELETE FROM outbox").update();
  }

  @AfterEach
  void stop() {
    contexts.forEach(ConfigurableApplicationContext::close);
  }

  @Test
  void brokerDownKeepsRowsPendingAndTheyArePublishedInOrderWhenItIsBack() throws Exception {
    ConfigurableApplicationContext down =
        start("localhost:1", "--spring.kafka.producer.properties.max.block.ms=1500");
    List<UUID> aggregates = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    OutboxRepository outbox = down.getBean(OutboxRepository.class);
    TransactionTemplate tx =
        new TransactionTemplate(down.getBean(PlatformTransactionManager.class));
    for (UUID aggregate : aggregates) {
      tx.executeWithoutResult(
          s ->
              outbox.registrar(
                  new NovaMensagem(
                      "EVENTO", aggregate, "event.published", Map.of("n", aggregate.toString())),
                  Instant.now()));
    }

    int whileDown = down.getBean(OutboxRelayService.class).publicarPendentes();

    assertThat(whileDown).isZero();
    assertThat(pending(down)).isEqualTo(3);

    ConfigurableApplicationContext back = start(KAFKA.getBootstrapServers());
    int afterwards = back.getBean(OutboxRelayService.class).publicarPendentes();

    assertThat(afterwards).isEqualTo(3);
    assertThat(pending(back)).isZero();
    assertThat(
            consume(aggregates.size(), r -> aggregates.contains(UUID.fromString(r.key()))).stream()
                .map(ConsumerRecord::key))
        .containsExactlyElementsOf(aggregates.stream().map(UUID::toString).toList());
  }

  @Test
  void redeliveryKeepsTheSameEventId() throws Exception {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    UUID aggregate = UUID.randomUUID();
    ctx.getBean(OutboxRepository.class)
        .registrar(
            new NovaMensagem("EVENTO", aggregate, "event.published", Map.of()), Instant.now());
    JdbcClient jdbc = ctx.getBean(JdbcClient.class);
    UUID id = jdbc.sql("SELECT id FROM outbox").query(UUID.class).single();

    ctx.getBean(OutboxRelayService.class).publicarPendentes();
    // Simulates a crash after the broker confirmed but before the row was marked.
    jdbc.sql("UPDATE outbox SET publicado_em = NULL").update();
    ctx.getBean(OutboxRelayService.class).publicarPendentes();

    List<String> eventIds =
        consume(2, r -> aggregate.toString().equals(r.key())).stream()
            .map(r -> json.readTree(r.value()).path("eventId").asString())
            .toList();
    assertThat(eventIds).containsExactly(id.toString(), id.toString());
  }

  @Test
  void twoInstancesNeverTakeTheSameRows() throws Exception {
    ConfigurableApplicationContext ctx = start(KAFKA.getBootstrapServers());
    OutboxRepository outbox = ctx.getBean(OutboxRepository.class);
    TransactionTemplate tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
    tx.executeWithoutResult(
        s -> {
          for (int i = 0; i < 10; i++) {
            outbox.registrar(
                new NovaMensagem("EVENTO", UUID.randomUUID(), "event.published", Map.of()),
                Instant.now());
          }
        });
    CountDownLatch firstHoldsItsLocks = new CountDownLatch(1);
    CountDownLatch secondIsDone = new CountDownLatch(1);

    CompletableFuture<List<MensagemOutbox>> first =
        CompletableFuture.supplyAsync(
            () ->
                tx.execute(
                    s -> {
                      List<MensagemOutbox> mine = outbox.reservarPendentes(5);
                      firstHoldsItsLocks.countDown();
                      await(secondIsDone);
                      return mine;
                    }));
    firstHoldsItsLocks.await();
    List<MensagemOutbox> second = tx.execute(s -> outbox.reservarPendentes(10));
    secondIsDone.countDown();
    List<MensagemOutbox> firstRows = first.get();

    assertThat(firstRows).hasSize(5);
    assertThat(second).hasSize(5);
    assertThat(second.stream().map(MensagemOutbox::id))
        .doesNotContainAnyElementsOf(firstRows.stream().map(MensagemOutbox::id).toList());
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private long pending(ConfigurableApplicationContext ctx) {
    return ctx.getBean(JdbcClient.class)
        .sql("SELECT count(*) FROM outbox WHERE publicado_em IS NULL")
        .query(Long.class)
        .single();
  }

  private List<ConsumerRecord<String, String>> consume(
      int expected, java.util.function.Predicate<ConsumerRecord<String, String>> wanted) {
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
      consumer.subscribe(List.of("inventario.eventos"));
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

  /** A service instance with its relay switched off, so the test calls the relay by hand. */
  private ConfigurableApplicationContext start(String bootstrap, String... extra) throws Exception {
    List<String> args =
        new ArrayList<>(
            List.of(
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
                "--KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs",
                "--KAFKA_BOOTSTRAP_SERVERS=" + bootstrap,
                "--REDIS_HOST=localhost",
                "--REDIS_PORT=1",
                "--IMAGENS_DIR=" + Files.createTempDirectory("imagens"),
                "--outbox.relay.enabled=false"));
    args.addAll(List.of(extra));
    ConfigurableApplicationContext ctx =
        new SpringApplicationBuilder(InventarioApplication.class).run(args.toArray(String[]::new));
    contexts.add(ctx);
    return ctx;
  }
}
