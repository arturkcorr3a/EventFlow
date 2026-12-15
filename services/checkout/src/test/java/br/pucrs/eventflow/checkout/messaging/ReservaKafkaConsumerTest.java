package br.pucrs.eventflow.checkout.messaging;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import br.pucrs.eventflow.checkout.application.EncerramentoReservaService;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Event types of inventario.reservas mapped to reasons of the order (US-32, design D3). */
class ReservaKafkaConsumerTest {

  private final EncerramentoReservaService encerramento = mock(EncerramentoReservaService.class);
  private final ReservaKafkaConsumer consumer =
      new ReservaKafkaConsumer(new EnvelopeParser(JsonMapper.builder().build()), encerramento);

  private final UUID eventId = UUID.randomUUID();
  private final UUID reserva = UUID.randomUUID();

  @Test
  void expiredReservationExpiresTheOrder() {
    consumer.onReserva(record("reservation.expired"));

    verify(encerramento)
        .encerrar(
            eventId.toString(),
            ReservaKafkaConsumer.TOPIC,
            reserva,
            MotivoTransicao.RESERVA_EXPIRADA);
  }

  @Test
  void cancelledReservationExpiresTheOrderWithItsOwnReason() {
    consumer.onReserva(record("reservation.cancelled"));

    verify(encerramento)
        .encerrar(
            eventId.toString(),
            ReservaKafkaConsumer.TOPIC,
            reserva,
            MotivoTransicao.RESERVA_CANCELADA);
  }

  @Test
  void createdReservationIsIgnored() {
    consumer.onReserva(record("reservation.created"));

    verifyNoInteractions(encerramento);
  }

  @Test
  void malformedMessageIsInvalid() {
    assertThatThrownBy(
            () ->
                consumer.onReserva(
                    new ConsumerRecord<>(ReservaKafkaConsumer.TOPIC, 0, 0L, "k", "{oops")))
        .isInstanceOf(MensagemInvalidaException.class);
    verifyNoInteractions(encerramento);
  }

  private ConsumerRecord<String, String> record(String eventType) {
    String value =
        """
        {"eventId":"%s","eventType":"%s","schemaVersion":1,"timestamp":"2026-12-01T12:10:00Z",
         "source":"inventario","aggregateId":"%s","payload":{"reservaId":"%s"}}
        """
            .formatted(eventId, eventType, reserva, reserva);
    return new ConsumerRecord<>(ReservaKafkaConsumer.TOPIC, 0, 0L, reserva.toString(), value);
  }
}
