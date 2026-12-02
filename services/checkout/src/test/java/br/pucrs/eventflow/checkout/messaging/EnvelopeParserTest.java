package br.pucrs.eventflow.checkout.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.checkout.messaging.EnvelopeParser.Envelope;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** Envelope and reservation payload validation (US-32, design D8). */
class EnvelopeParserTest {

  private final EnvelopeParser parser = new EnvelopeParser(JsonMapper.builder().build());

  static String message(String eventId, int version, String reservaId) {
    String text =
        """
        {"eventId":"%s","eventType":"reservation.expired","schemaVersion":%d,
         "timestamp":"2026-12-01T12:10:00Z","source":"inventario","aggregateId":"%s",
         "payload":{"reservaId":"%s","estado":"EXPIRADA","novoCampo":1}}
        """
            .formatted(eventId, version, reservaId, reservaId);
    return text;
  }

  @Test
  void validMessageGivesTheReservation() {
    UUID eventId = UUID.randomUUID();
    UUID reserva = UUID.randomUUID();

    Envelope envelope = parser.parseEnvelope(message(eventId.toString(), 1, reserva.toString()));

    assertThat(envelope.eventId()).isEqualTo(eventId);
    assertThat(envelope.eventType()).isEqualTo("reservation.expired");
    assertThat(parser.reservaId(envelope)).isEqualTo(reserva);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "{malformed",
        "[]",
        "{\"eventType\":\"reservation.expired\",\"schemaVersion\":1,\"payload\":{}}",
        "{\"eventId\":\"x\",\"eventType\":\"reservation.expired\",\"schemaVersion\":1,"
            + "\"payload\":{}}",
        "{\"eventId\":\"6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11\",\"schemaVersion\":1,\"payload\":{}}",
        "{\"eventId\":\"6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11\",\"eventType\":\"x\","
            + "\"schemaVersion\":\"1\",\"payload\":{}}",
        "{\"eventId\":\"6f1c2a7e-3d4b-4c55-9a1e-2b7d9c0e8f11\",\"eventType\":\"x\","
            + "\"schemaVersion\":1,\"payload\":[]}"
      })
  void invalidEnvelopeIsRejected(String raw) {
    assertThatThrownBy(() -> parser.parseEnvelope(raw))
        .isInstanceOf(MensagemInvalidaException.class);
  }

  @Test
  void nullBodyIsRejected() {
    assertThatThrownBy(() -> parser.parseEnvelope(null))
        .isInstanceOf(MensagemInvalidaException.class);
  }

  @Test
  void unsupportedVersionIsRejected() {
    Envelope envelope =
        parser.parseEnvelope(
            message(UUID.randomUUID().toString(), 2, UUID.randomUUID().toString()));

    assertThatThrownBy(() -> parser.reservaId(envelope))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("schemaVersion 2");
  }

  @Test
  void invalidReservationIsRejected() {
    Envelope envelope = parser.parseEnvelope(message(UUID.randomUUID().toString(), 1, "nope"));

    assertThatThrownBy(() -> parser.reservaId(envelope))
        .isInstanceOf(MensagemInvalidaException.class)
        .hasMessageContaining("reservaId");
  }
}
