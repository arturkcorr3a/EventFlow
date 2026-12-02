package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.inventario.application.ConfirmacaoPagamentoService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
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
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;

/**
 * Inventário scenarios of the consistencia-pedido spec (US-32): {@code order.paid} consumed from a
 * real Kafka confirms the reservation and sells its seats, or records a conflict when the
 * reservation is no longer open.
 */
@ExtendWith(OutputCaptureExtension.class)
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class ConfirmacaoPagamentoIT extends IntegrationTestSupport {

  static final String DLT = PEDIDOS_TOPIC + ".DLT";

  /** Enough runs of the expiration worker (every 100 ms) to have expired anything it would. */
  static final Duration SEVERAL_RUNS = Duration.ofMillis(600);

  static final KafkaProducer<String, String> PRODUCER =
      new KafkaProducer<>(
          Map.of(
              ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
              ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName(),
              ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName()));

  @AfterAll
  static void closeProducer() {
    PRODUCER.close();
  }

  // ---------------------------------------------------------------- confirmation

  @Test
  void paymentOfAnActiveReservationConfirmsItAndSellsTheSeat() throws Exception {
    Compra compra = novaCompra();
    final int numeradoAntes = disponivel(compra.loteNumerado());
    final int pistaAntes = disponivel(compra.lotePista());

    String eventId = send(0, compra.reserva(), "order.paid");

    awaitProcessed(eventId);
    assertThat(estadoReserva(compra.reserva())).isEqualTo("CONFIRMADA");
    assertThat(estadoAssento(compra.assento())).isEqualTo("VENDIDO");
    assertThat(disponivel(compra.loteNumerado())).isEqualTo(numeradoAntes);
    assertThat(disponivel(compra.lotePista())).isEqualTo(pistaAntes);
  }

  @Test
  void confirmedReservationDoesNotExpire() throws Exception {
    Compra compra = novaCompra();
    awaitProcessed(send(1, compra.reserva(), "order.paid"));

    CLOCK.advance(Duration.ofMinutes(10));
    Thread.sleep(SEVERAL_RUNS.toMillis());

    assertThat(estadoReserva(compra.reserva())).isEqualTo("CONFIRMADA");
    assertThat(estadoAssento(compra.assento())).isEqualTo("VENDIDO");
    assertThat(outboxRows(compra.reserva(), "reservation.expired")).isZero();
  }

  /**
   * US-30, design D2: the deadline is judged by {@code pagoEm}. The test holds the row of the
   * reservation, so the expiration worker (SKIP LOCKED) cannot expire it while the clock passes the
   * deadline and the consumer waits for the same row; when the test lets go, the consumer gets it.
   */
  @Test
  void paymentMadeInTimeIsConfirmedEvenWhenConsumedAfterTheDeadline() throws Exception {
    Compra compra = novaCompra();
    Instant pagoEm = CLOCK.instant();
    final double antes = conflitos("ATIVA_VENCIDA");
    String eventId;
    try (Connection lock =
        DriverManager.getConnection(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword())) {
      lock.setAutoCommit(false);
      try (PreparedStatement row =
          lock.prepareStatement("SELECT id FROM reserva WHERE id = ? FOR UPDATE")) {
        row.setObject(1, compra.reserva());
        row.executeQuery().close();
      }
      CLOCK.advance(Duration.ofMinutes(10).plusSeconds(5));

      eventId = send(0, UUID.randomUUID(), compra.reserva(), "order.paid", pagoEm);
      await("the consumer to wait for the reservation", () -> waitingForLocks() > 0);
      Thread.sleep(SEVERAL_RUNS.toMillis());
      assertThat(estadoReserva(compra.reserva())).isEqualTo("ATIVA");
      lock.rollback();
    }

    awaitProcessed(eventId);
    assertThat(estadoReserva(compra.reserva())).isEqualTo("CONFIRMADA");
    assertThat(estadoAssento(compra.assento())).isEqualTo("VENDIDO");
    assertThat(conflitos("ATIVA_VENCIDA")).isEqualTo(antes);
  }

  @Test
  void paymentMadeAfterTheDeadlineIsConflict() throws Exception {
    Compra compra = novaCompra();
    final double antes = conflitos("ATIVA_VENCIDA");
    Instant depoisDoPrazo = CLOCK.instant().plus(Duration.ofMinutes(10)).plusSeconds(1);

    awaitProcessed(send(1, UUID.randomUUID(), compra.reserva(), "order.paid", depoisDoPrazo));

    assertThat(estadoReserva(compra.reserva())).isEqualTo("ATIVA");
    assertThat(estadoAssento(compra.assento())).isEqualTo("RESERVADO");
    await("the conflict to be counted", () -> conflitos("ATIVA_VENCIDA") == antes + 1);
  }

  // ---------------------------------------------------------------- conflicts

  @Test
  void paymentOfAnExpiredReservationIsConflict(CapturedOutput output) throws Exception {
    Compra compra = novaCompra();
    CLOCK.advance(Duration.ofMinutes(10));
    await("the reservation to expire", () -> "EXPIRADA".equals(estadoReserva(compra.reserva())));
    final double antes = conflitos("EXPIRADA");
    UUID pedido = UUID.randomUUID();

    String eventId = send(2, pedido, compra.reserva(), "order.paid");

    awaitProcessed(eventId);
    assertThat(estadoReserva(compra.reserva())).isEqualTo("EXPIRADA");
    assertThat(estadoAssento(compra.assento())).isEqualTo("LIVRE");
    await("the conflict to be counted", () -> conflitos("EXPIRADA") == antes + 1);
    assertThat(output.getOut())
        .contains(
            "Payment of order "
                + pedido
                + " not applied: reservation "
                + compra.reserva()
                + " is EXPIRADA");
    assertThat(readDlt(r -> r.value().contains(eventId), Duration.ofSeconds(2))).isEmpty();
  }

  @Test
  void paymentOfACancelledReservationIsConflict() throws Exception {
    UUID cliente = UUID.randomUUID();
    Compra compra = novaCompra(cliente);
    assertThat(
            post("/api/inventario/reservas/" + compra.reserva() + "/cancelamento", "", cliente)
                .statusCode())
        .isEqualTo(200);
    final double antes = conflitos("CANCELADA");

    awaitProcessed(send(3, compra.reserva(), "order.paid"));

    assertThat(estadoReserva(compra.reserva())).isEqualTo("CANCELADA");
    assertThat(estadoAssento(compra.assento())).isEqualTo("LIVRE");
    await("the conflict to be counted", () -> conflitos("CANCELADA") == antes + 1);
  }

  @Test
  void paymentOfAMissingReservationIsConflict() throws Exception {
    final double antes = conflitos(ConfirmacaoPagamentoService.NAO_ENCONTRADA);

    awaitProcessed(send(4, UUID.randomUUID(), "order.paid"));

    await(
        "the conflict to be counted",
        () -> conflitos(ConfirmacaoPagamentoService.NAO_ENCONTRADA) == antes + 1);
  }

  // ---------------------------------------------------------------- idempotency

  @Test
  void samePaymentTwiceConfirmsOnce() throws Exception {
    Compra compra = novaCompra();
    String eventId = UUID.randomUUID().toString();
    String message = message(eventId, "order.paid", UUID.randomUUID(), compra.reserva());

    sendRaw(5, compra.reserva(), message);
    sendRaw(5, compra.reserva(), message);
    awaitProcessed(send(5, UUID.randomUUID(), "order.paid"));

    assertThat(processados(eventId)).isEqualTo(1);
    assertThat(estadoReserva(compra.reserva())).isEqualTo("CONFIRMADA");
    assertThat(estadoAssento(compra.assento())).isEqualTo("VENDIDO");
    // The repeat did not try to sell the seat again (which would fail and go to the DLT).
    assertThat(readDlt(r -> r.value().contains(eventId), Duration.ofSeconds(2))).isEmpty();
  }

  @Test
  void repeatedConflictIsCountedOnce() throws Exception {
    Compra compra = novaCompra();
    CLOCK.advance(Duration.ofMinutes(10));
    await("the reservation to expire", () -> "EXPIRADA".equals(estadoReserva(compra.reserva())));
    final double antes = conflitos("EXPIRADA");
    String message =
        message(UUID.randomUUID().toString(), "order.paid", UUID.randomUUID(), compra.reserva());

    sendRaw(0, compra.reserva(), message);
    sendRaw(0, compra.reserva(), message);
    awaitProcessed(send(0, UUID.randomUUID(), "order.paid"));

    assertThat(conflitos("EXPIRADA")).isEqualTo(antes + 1);
  }

  @Test
  void statusChangeIsIgnored() throws Exception {
    Compra compra = novaCompra();

    String ignored = send(1, compra.reserva(), "order.status-changed");
    awaitProcessed(send(1, UUID.randomUUID(), "order.paid"));

    assertThat(processados(ignored)).isZero();
    assertThat(estadoReserva(compra.reserva())).isEqualTo("ATIVA");
    assertThat(estadoAssento(compra.assento())).isEqualTo("RESERVADO");
  }

  // ---------------------------------------------------------------- failures

  @Test
  void transientFailureIsRetriedThenSentToTheDeadLetterTopic() throws Exception {
    Compra compra = novaCompra();
    // A seat sold outside the flow makes the sale fail on every attempt.
    setEstadoAssento(compra.assento(), "VENDIDO");
    try {
      String eventId = send(2, compra.reserva(), "order.paid");

      List<ConsumerRecord<String, String>> mortas =
          readDlt(r -> r.value().contains(eventId), Duration.ofSeconds(30));
      assertThat(mortas).hasSize(1);
      assertThat(mortas.get(0).partition()).isEqualTo(2);
      assertThat(estadoReserva(compra.reserva())).isEqualTo("ATIVA");
      assertThat(processados(eventId)).isZero();
    } finally {
      // Lets the expiration worker give the place back later, as it would for any reservation.
      setEstadoAssento(compra.assento(), "RESERVADO");
    }
  }

  @Test
  void paymentWithoutItsInstantGoesStraightToTheDeadLetterTopic() throws Exception {
    String eventId = UUID.randomUUID().toString();
    String key = UUID.randomUUID().toString();
    String message =
        """
        {"eventId":"%s","eventType":"order.paid","schemaVersion":1,
         "timestamp":"2026-12-01T12:05:00Z","source":"checkout","aggregateId":"%s",
         "payload":{"pedidoId":"%s","reservaId":"%s"}}
        """
            .formatted(eventId, key, key, UUID.randomUUID());

    PRODUCER.send(new ProducerRecord<>(PEDIDOS_TOPIC, 1, key, message)).get(10, TimeUnit.SECONDS);

    List<ConsumerRecord<String, String>> mortas =
        readDlt(r -> key.equals(r.key()), Duration.ofSeconds(30));
    assertThat(mortas).hasSize(1);
    assertThat(processados(eventId)).isZero();
  }

  @Test
  void paymentWithoutReservationGoesStraightToTheDeadLetterTopic() throws Exception {
    String eventId = UUID.randomUUID().toString();
    String key = UUID.randomUUID().toString();
    String message =
        """
        {"eventId":"%s","eventType":"order.paid","schemaVersion":1,
         "timestamp":"2026-12-01T12:05:00Z","source":"checkout","aggregateId":"%s",
         "payload":{"pedidoId":"%s"}}
        """
            .formatted(eventId, key, key);

    PRODUCER.send(new ProducerRecord<>(PEDIDOS_TOPIC, 3, key, message)).get(10, TimeUnit.SECONDS);

    List<ConsumerRecord<String, String>> mortas =
        readDlt(r -> key.equals(r.key()), Duration.ofSeconds(30));
    assertThat(mortas).hasSize(1);
    assertThat(mortas.get(0).partition()).isEqualTo(3);
    assertThat(processados(eventId)).isZero();
  }

  // ---------------------------------------------------------------- fixtures

  /** A reservation of one numbered seat and one standing place, with its lots. */
  record Compra(UUID reserva, UUID assento, UUID loteNumerado, UUID lotePista) {}

  static Compra novaCompra() throws Exception {
    return novaCompra(UUID.randomUUID());
  }

  static Compra novaCompra(UUID cliente) throws Exception {
    UUID evento = eventoOnSale();
    UUID numerado = setor(evento, "NUMERADO", 10);
    UUID assento = assentos(numerado, 1).get(0);
    UUID loteNumerado = loteOnSale(numerado, 1, "250.00", 10);
    UUID pista = setor(evento, "PISTA", 10);
    UUID lotePista = loteOnSale(pista, 1, "90.00", 10);
    JsonNode body =
        json(
            post(
                "/api/inventario/reservas",
                reservaBody(evento, List.of(assento), Map.of(pista, 1)),
                cliente));
    UUID reserva = UUID.fromString(body.path("id").asString());
    return new Compra(reserva, assento, loteNumerado, lotePista);
  }

  /** Publishes an order event as the outbox of the Checkout does; returns its eventId. */
  static String send(int partition, UUID reservaId, String eventType) throws Exception {
    return send(partition, UUID.randomUUID(), reservaId, eventType);
  }

  static String send(int partition, UUID pedidoId, UUID reservaId, String eventType)
      throws Exception {
    return send(partition, pedidoId, reservaId, eventType, CLOCK.instant());
  }

  /** Publishes an order event paid at {@code pagoEm}; returns its eventId. */
  static String send(int partition, UUID pedidoId, UUID reservaId, String eventType, Instant pagoEm)
      throws Exception {
    String eventId = UUID.randomUUID().toString();
    sendRaw(partition, pedidoId, message(eventId, eventType, pedidoId, reservaId, pagoEm));
    return eventId;
  }

  static void sendRaw(int partition, UUID key, String message) throws Exception {
    PRODUCER
        .send(new ProducerRecord<>(PEDIDOS_TOPIC, partition, key.toString(), message))
        .get(10, TimeUnit.SECONDS);
  }

  /** Envelope and the fields of section 5.4 of docs/estrutura-mensageria-kafka.md. */
  static String message(String eventId, String eventType, UUID pedidoId, UUID reservaId) {
    return message(eventId, eventType, pedidoId, reservaId, CLOCK.instant());
  }

  static String message(
      String eventId, String eventType, UUID pedidoId, UUID reservaId, Instant pagoEm) {
    String text =
        """
        {"eventId":"%s","eventType":"%s","schemaVersion":1,"timestamp":"2026-12-01T12:05:00Z",
         "source":"checkout","aggregateId":"%s",
         "payload":{"pedidoId":"%s","reservaId":"%s","eventoId":"%s","clienteId":"%s",
                    "eventoNome":"Festival de Verão","eventoDataHora":"2027-01-15T22:00:00Z",
                    "eventoLocal":"Arena","clienteNome":"Maria Silva",
                    "clienteEmail":"maria@example.com","valorTotal":340.00,
                    "pagoEm":"%s","itens":[]}}
        """
            .formatted(
                eventId,
                eventType,
                pedidoId,
                pedidoId,
                reservaId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                pagoEm);
    return text;
  }

  /** Sessions of the test database waiting for a row lock. */
  static long waitingForLocks() {
    return JDBC.sql(
            "SELECT count(*) FROM pg_stat_activity"
                + " WHERE datname = current_database() AND wait_event_type = 'Lock'")
        .query(Long.class)
        .single();
  }

  static void awaitProcessed(String eventId) throws InterruptedException {
    await("message " + eventId + " to be processed", () -> processados(eventId) == 1);
  }

  static long processados(String eventId) {
    return JDBC.sql(
            "SELECT count(*) FROM evento_processado WHERE consumidor = 'inventario'"
                + " AND evento_id = :id AND origem = 'checkout.pedidos'")
        .param("id", eventId)
        .query(Long.class)
        .single();
  }

  static double conflitos(String estado) {
    Counter counter =
        SERVICE
            .getBean(MeterRegistry.class)
            .find(ConfirmacaoPagamentoService.CONFLITO_METRIC)
            .tag("estado", estado)
            .counter();
    return counter == null ? 0 : counter.count();
  }

  static List<ConsumerRecord<String, String>> readDlt(
      Predicate<ConsumerRecord<String, String>> wanted, Duration timeout) {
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
      Instant deadline = Instant.now().plus(timeout);
      while (records.isEmpty() && Instant.now().isBefore(deadline)) {
        for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofMillis(250))) {
          if (r.value() != null && wanted.test(r)) {
            records.add(r);
          }
        }
      }
    }
    return records;
  }
}
