package br.pucrs.eventflow.checkout.messaging;

import br.pucrs.eventflow.checkout.application.EncerramentoReservaService;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.messaging.EnvelopeParser.Envelope;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code inventario.reservas} in the consumer group {@code checkout} (US-32,
 * docs/estrutura-mensageria-kafka.md §3.2): an expired or cancelled reservation expires its order.
 * Other event types, such as {@code reservation.created}, are ignored without recording anything.
 */
@Component
class ReservaKafkaConsumer {

  static final String TOPIC = "inventario.reservas";

  /** The reason each handled event type applies to the order (design D3 and D4). */
  static final Map<String, MotivoTransicao> MOTIVOS =
      Map.of(
          "reservation.expired", MotivoTransicao.RESERVA_EXPIRADA,
          "reservation.cancelled", MotivoTransicao.RESERVA_CANCELADA);

  private static final Logger LOG = LoggerFactory.getLogger(ReservaKafkaConsumer.class);

  private final EnvelopeParser parser;
  private final EncerramentoReservaService encerramento;

  ReservaKafkaConsumer(EnvelopeParser parser, EncerramentoReservaService encerramento) {
    this.parser = parser;
    this.encerramento = encerramento;
  }

  @KafkaListener(topics = TOPIC, groupId = "${spring.kafka.consumer.group-id:checkout}")
  void onReserva(ConsumerRecord<String, String> record) {
    Envelope envelope = parser.parseEnvelope(record.value());
    MotivoTransicao motivo = MOTIVOS.get(envelope.eventType());
    if (motivo == null) {
      LOG.debug("Ignoring unhandled eventType {} on {}", envelope.eventType(), record.topic());
      return;
    }
    encerramento.encerrar(
        envelope.eventId().toString(), record.topic(), parser.reservaId(envelope), motivo);
  }
}
