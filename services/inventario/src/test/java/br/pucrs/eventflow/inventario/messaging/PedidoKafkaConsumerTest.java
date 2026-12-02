package br.pucrs.eventflow.inventario.messaging;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import br.pucrs.eventflow.inventario.application.ConfirmacaoPagamentoService;
import java.time.Instant;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Only order.paid reaches the confirmation of the reservation (US-32). */
class PedidoKafkaConsumerTest {

  private final ConfirmacaoPagamentoService confirmacao = mock(ConfirmacaoPagamentoService.class);
  private final PedidoKafkaConsumer consumer =
      new PedidoKafkaConsumer(new EnvelopeParser(JsonMapper.builder().build()), confirmacao);

  private final UUID eventId = UUID.randomUUID();
  private final UUID pedido = UUID.randomUUID();
  private final UUID reserva = UUID.randomUUID();

  @Test
  void orderPaidConfirmsTheReservation() {
    consumer.onPedido(record("order.paid"));

    verify(confirmacao)
        .confirmar(
            eventId.toString(),
            PedidoKafkaConsumer.TOPIC,
            pedido,
            reserva,
            Instant.parse("2026-12-01T12:04:30Z"));
  }

  @Test
  void statusChangeIsIgnored() {
    consumer.onPedido(record("order.status-changed"));

    verifyNoInteractions(confirmacao);
  }

  @Test
  void malformedMessageIsInvalid() {
    assertThatThrownBy(
            () ->
                consumer.onPedido(
                    new ConsumerRecord<>(PedidoKafkaConsumer.TOPIC, 0, 0L, "k", "{oops")))
        .isInstanceOf(MensagemInvalidaException.class);
    verifyNoInteractions(confirmacao);
  }

  private ConsumerRecord<String, String> record(String eventType) {
    String value =
        """
        {"eventId":"%s","eventType":"%s","schemaVersion":1,"timestamp":"2026-12-01T12:05:00Z",
         "source":"checkout","aggregateId":"%s",
         "payload":{"pedidoId":"%s","reservaId":"%s","pagoEm":"2026-12-01T12:04:30Z"}}
        """
            .formatted(eventId, eventType, pedido, pedido, reserva);
    return new ConsumerRecord<>(PedidoKafkaConsumer.TOPIC, 0, 0L, pedido.toString(), value);
  }
}
