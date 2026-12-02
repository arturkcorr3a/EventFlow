package br.pucrs.eventflow.telemetria.messaging;

import br.pucrs.eventflow.telemetria.application.IngestaoEventosService;
import br.pucrs.eventflow.telemetria.messaging.EnvelopeParser.Envelope;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes navigation and domain topics in consumer group {@code telemetria} (US-41.3,
 * docs/estrutura-mensageria-kafka.md §3.2). Unhandled event types are ignored without error.
 */
@Component
class TelemetriaKafkaConsumer {

  static final String TOPIC_NAVEGACAO = "telemetria.navegacao";
  static final String TOPIC_EVENTOS = "inventario.eventos";
  static final String TOPIC_RESERVAS = "inventario.reservas";
  static final String TOPIC_PEDIDOS = "checkout.pedidos";
  static final String TOPIC_INGRESSOS = "emissao.ingressos";

  private static final Set<String> RESERVA_TYPES =
      Set.of("reservation.created", "reservation.expired", "reservation.cancelled");

  private static final Logger log = LoggerFactory.getLogger(TelemetriaKafkaConsumer.class);

  private final EnvelopeParser parser;
  private final IngestaoEventosService ingestao;

  TelemetriaKafkaConsumer(EnvelopeParser parser, IngestaoEventosService ingestao) {
    this.parser = parser;
    this.ingestao = ingestao;
  }

  @KafkaListener(topics = TOPIC_NAVEGACAO, groupId = "${spring.kafka.consumer.group-id:telemetria}")
  void onNavegacao(ConsumerRecord<String, String> record) {
    Envelope envelope = parser.parseEnvelope(record.value());
    if (!"navigation.recorded".equals(envelope.eventType())) {
      log.debug("Ignoring unhandled eventType {} on {}", envelope.eventType(), record.topic());
      return;
    }
    ingestao.ingerirNavegacao(
        envelope.eventId().toString(), record.topic(), parser.parseNavegacao(envelope));
  }

  @KafkaListener(topics = TOPIC_EVENTOS, groupId = "${spring.kafka.consumer.group-id:telemetria}")
  void onEventos(ConsumerRecord<String, String> record) {
    Envelope envelope = parser.parseEnvelope(record.value());
    if (!"event.published".equals(envelope.eventType())) {
      log.debug("Ignoring unhandled eventType {} on {}", envelope.eventType(), record.topic());
      return;
    }
    ingestao.ingerirEventoPublicado(
        envelope.eventId().toString(), record.topic(), parser.parseEventoPublicado(envelope));
  }

  @KafkaListener(topics = TOPIC_RESERVAS, groupId = "${spring.kafka.consumer.group-id:telemetria}")
  void onReservas(ConsumerRecord<String, String> record) {
    Envelope envelope = parser.parseEnvelope(record.value());
    if (!RESERVA_TYPES.contains(envelope.eventType())) {
      log.debug("Ignoring unhandled eventType {} on {}", envelope.eventType(), record.topic());
      return;
    }
    ingestao.ingerirReserva(
        envelope.eventId().toString(), record.topic(), parser.parseReserva(envelope));
  }

  @KafkaListener(topics = TOPIC_PEDIDOS, groupId = "${spring.kafka.consumer.group-id:telemetria}")
  void onPedidos(ConsumerRecord<String, String> record) {
    Envelope envelope = parser.parseEnvelope(record.value());
    if (!"order.paid".equals(envelope.eventType())) {
      log.debug("Ignoring unhandled eventType {} on {}", envelope.eventType(), record.topic());
      return;
    }
    ingestao.ingerirPedidoPago(
        envelope.eventId().toString(), record.topic(), parser.parsePedidoPago(envelope));
  }

  @KafkaListener(topics = TOPIC_INGRESSOS, groupId = "${spring.kafka.consumer.group-id:telemetria}")
  void onIngressos(ConsumerRecord<String, String> record) {
    Envelope envelope = parser.parseEnvelope(record.value());
    if (!"ticket.issued".equals(envelope.eventType())) {
      log.debug("Ignoring unhandled eventType {} on {}", envelope.eventType(), record.topic());
      return;
    }
    ingestao.ingerirIngressosEmitidos(
        envelope.eventId().toString(), record.topic(), parser.parseIngressosEmitidos(envelope));
  }
}
