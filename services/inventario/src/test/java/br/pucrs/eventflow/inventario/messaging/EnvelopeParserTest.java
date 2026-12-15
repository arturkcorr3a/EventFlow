package br.pucrs.eventflow.inventario.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.inventario.messaging.EnvelopeParser.Envelope;
import br.pucrs.eventflow.inventario.messaging.EnvelopeParser.PedidoPago;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** Envelope and order.paid payload validation (US-32, design D8). */
class EnvelopeParserTest {

  private final EnvelopeParser parser = new EnvelopeParser(JsonMapper.builder().build());

  static String orderPaid(int version, String pedidoId, String reservaId) {
    String text =
        """
        {"eventId":"%s","eventType":"order.paid","schemaVersion":%d,
         "timestamp":"2026-12-01T12:05:00Z","source":"checkout","aggregateId":"%s",
         "payload":{"pedidoId":"%s","reservaId":"%s","valorTotal":370.00,
                    "pagoEm":"2026-12-01T12:04:30Z","itens":[]}}
        """
            .formatted(UUID.randomUUID(), version, pedidoId, pedidoId, reservaId);
    return text;
  }

  @Test
  void validOrderPaidGivesOrderAndReservation() {
    UUID pedido = UUID.randomUUID();
    UUID reserva = UUID.randomUUID();

    PedidoPago pago =
        parser.pedidoPago(
            parser.parseEnvelope(orderPaid(1, pedido.toString(), reserva.toString())));

    assertThat(pago)
        .isEqualTo(new PedidoPago(pedido, reserva, Instant.parse("2026-12-01T12:04:30Z")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", ",\"pagoEm\":\"ontem\""})
  void orderPaidWithoutValidPaymentInstantIsRejected(String pagoEm) {
    Envelope envelope =
        parser.parseEnvelope(
            """
            {"eventId":"%s","eventType":"order.paid","schemaVersion":1,
             "payload":{"pedidoId":"%s","reservaId":"%s"%s}}
            """
                .formatted(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), pagoEm));

    assertThatThrownBy(() -> parser.pedidoPago(envelope))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("pagoEm");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "not json",
        "\"text\"",
        "{\"eventId\":\"6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11\",\"eventType\":\"order.paid\","
            + "\"payload\":{}}",
        "{\"eventId\":\"6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11\",\"eventType\":\"\","
            + "\"schemaVersion\":1,\"payload\":{}}",
        "{\"eventId\":\"6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11\",\"eventType\":\"order.paid\","
            + "\"schemaVersion\":1}"
      })
  void invalidEnvelopeIsRejected(String raw) {
    assertThatThrownBy(() -> parser.parseEnvelope(raw))
        .isInstanceOf(MensagemInvalidaException.class);
  }

  @Test
  void orderPaidWithoutReservationIsRejected() {
    Envelope envelope =
        parser.parseEnvelope(
            """
            {"eventId":"%s","eventType":"order.paid","schemaVersion":1,
             "payload":{"pedidoId":"%s"}}
            """
                .formatted(UUID.randomUUID(), UUID.randomUUID()));

    assertThatThrownBy(() -> parser.pedidoPago(envelope))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("reservaId");
  }

  @Test
  void unsupportedVersionIsRejected() {
    Envelope envelope =
        parser.parseEnvelope(
            orderPaid(3, UUID.randomUUID().toString(), UUID.randomUUID().toString()));

    assertThatThrownBy(() -> parser.pedidoPago(envelope))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("schemaVersion 3");
  }
}
