package br.pucrs.eventflow.inventario.messaging;

import br.pucrs.eventflow.inventario.application.ConfirmacaoPagamentoService;
import br.pucrs.eventflow.inventario.messaging.EnvelopeParser.Envelope;
import br.pucrs.eventflow.inventario.messaging.EnvelopeParser.PedidoPago;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code checkout.pedidos} in the consumer group {@code inventario} (US-32,
 * docs/estrutura-mensageria-kafka.md §3.2): a paid order confirms its reservation and sells its
 * seats. Other event types, such as {@code order.status-changed}, are ignored without recording
 * anything.
 */
@Component
class PedidoKafkaConsumer {

  static final String TOPIC = "checkout.pedidos";
  static final String ORDER_PAID = "order.paid";

  private static final Logger LOG = LoggerFactory.getLogger(PedidoKafkaConsumer.class);

  private final EnvelopeParser parser;
  private final ConfirmacaoPagamentoService confirmacao;

  PedidoKafkaConsumer(EnvelopeParser parser, ConfirmacaoPagamentoService confirmacao) {
    this.parser = parser;
    this.confirmacao = confirmacao;
  }

  @KafkaListener(topics = TOPIC, groupId = "${spring.kafka.consumer.group-id:inventario}")
  void onPedido(ConsumerRecord<String, String> record) {
    Envelope envelope = parser.parseEnvelope(record.value());
    if (!ORDER_PAID.equals(envelope.eventType())) {
      LOG.debug("Ignoring unhandled eventType {} on {}", envelope.eventType(), record.topic());
      return;
    }
    PedidoPago pago = parser.pedidoPago(envelope);
    confirmacao.confirmar(
        envelope.eventId().toString(),
        record.topic(),
        pago.pedidoId(),
        pago.reservaId(),
        pago.pagoEm());
  }
}
