package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Scenarios "Evento de reserva criada" (reserva-assentos) and "Mensagem de reserva publicada"
 * (outbox-inventario), reading the topic with a real Kafka consumer.
 */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class ReservaEventosIT extends IntegrationTestSupport {

  @Test
  void createdReservationIsWrittenToTheOutboxAndPublished() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "NUMERADO", 10);
    UUID assento = assentos(setor, 1).get(0);
    UUID lote = loteOnSale(setor, 1, "250.00", 10);

    JsonNode reserva =
        json(
            post(
                "/api/inventario/reservas",
                reservaBody(evento, List.of(assento), Map.of()),
                cliente));
    UUID reservaId = UUID.fromString(reserva.path("id").asString());

    Map<String, Object> row =
        JDBC.sql("SELECT id, agregado_tipo, tipo_evento FROM outbox WHERE agregado_id = :id")
            .param("id", reservaId)
            .query()
            .singleRow();
    assertThat(row.get("agregado_tipo")).isEqualTo("RESERVA");
    assertThat(row.get("tipo_evento")).isEqualTo("reservation.created");

    ConsumerRecord<String, String> message =
        readMessage(reservaId.toString(), "reservation.created");
    JsonNode envelope = JSON.readTree(message.value());
    assertThat(envelope.path("eventId").asString()).isEqualTo(row.get("id").toString());
    assertThat(envelope.path("eventType").asString()).isEqualTo("reservation.created");
    assertThat(envelope.path("schemaVersion").asInt()).isEqualTo(1);
    assertThat(envelope.path("source").asString()).isEqualTo("inventario");
    assertThat(envelope.path("aggregateId").asString()).isEqualTo(reservaId.toString());
    assertThat(envelope.path("timestamp").asString()).isNotBlank();

    JsonNode payload = envelope.path("payload");
    assertThat(payload.path("reservaId").asString()).isEqualTo(reservaId.toString());
    assertThat(payload.path("eventoId").asString()).isEqualTo(evento.toString());
    assertThat(payload.path("clienteId").asString()).isEqualTo(cliente.toString());
    assertThat(payload.path("estado").asString()).isEqualTo("ATIVA");
    assertThat(Instant.parse(payload.path("expiraEm").asString()))
        .isEqualTo(Instant.parse(payload.path("criadaEm").asString()).plus(Duration.ofMinutes(10)));
    assertThat(payload.path("encerradaEm").isNull()).isTrue();
    JsonNode item = payload.path("itens").get(0);
    assertThat(item.path("setorId").asString()).isEqualTo(setor.toString());
    assertThat(item.path("loteId").asString()).isEqualTo(lote.toString());
    assertThat(item.path("assentoId").asString()).isEqualTo(assento.toString());
    assertThat(item.path("precoUnitario").decimalValue()).isEqualByComparingTo("250.00");

    await(
        "the outbox row to be marked as published",
        () ->
            JDBC.sql("SELECT publicado_em IS NOT NULL FROM outbox WHERE agregado_id = :id")
                .param("id", reservaId)
                .query(Boolean.class)
                .single());
  }
}
