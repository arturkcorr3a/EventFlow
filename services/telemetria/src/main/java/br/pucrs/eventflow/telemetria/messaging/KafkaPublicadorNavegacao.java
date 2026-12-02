package br.pucrs.eventflow.telemetria.messaging;

import br.pucrs.eventflow.telemetria.application.PublicadorNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Publishes navigation events directly to {@code telemetria.navegacao} with {@code sessaoId} as
 * partition key (docs/estrutura-mensageria-kafka.md §§3.1, 4, 5.6, 6.1). Failures are logged and
 * dropped so navigation is never delayed.
 */
@Component
class KafkaPublicadorNavegacao implements PublicadorNavegacao {

  static final String TOPIC = "telemetria.navegacao";
  static final String EVENT_TYPE = "navigation.recorded";
  static final String SOURCE = "telemetria";
  static final int SCHEMA_VERSION = 1;

  private static final Logger log = LoggerFactory.getLogger(KafkaPublicadorNavegacao.class);

  private final KafkaTemplate<String, String> kafka;
  private final JsonMapper json;

  KafkaPublicadorNavegacao(KafkaTemplate<String, String> kafka, JsonMapper json) {
    this.kafka = kafka;
    this.json = json;
  }

  @Override
  public void publicar(EventoNavegacao evento) {
    String message = envelope(evento);
    try {
      CompletableFuture<SendResult<String, String>> future =
          kafka.send(TOPIC, evento.sessaoId(), message);
      if (future != null) {
        future.whenComplete(
            (result, error) -> {
              if (error != null) {
                log.warn(
                    "Failed to publish navigation event {} to {}: {}",
                    evento.id(),
                    TOPIC,
                    error.getMessage());
              }
            });
      }
    } catch (RuntimeException error) {
      log.warn(
          "Could not dispatch navigation event {} to {}: {}",
          evento.id(),
          TOPIC,
          error.getMessage());
    }
  }

  String envelope(EventoNavegacao evento) {
    ObjectNode payload = json.createObjectNode();
    payload.put("eventoId", evento.eventoId().toString());
    payload.put("sessaoId", evento.sessaoId());
    if (evento.clienteId() != null) {
      payload.put("clienteId", evento.clienteId().toString());
    } else {
      payload.putNull("clienteId");
    }
    payload.put("tipo", evento.tipo().name());
    if (evento.setorId() != null) {
      payload.put("setorId", evento.setorId().toString());
    } else {
      payload.putNull("setorId");
    }
    payload.put("ocorridoEm", evento.ocorridoEm().toString());

    ObjectNode envelope = json.createObjectNode();
    envelope.put("eventId", evento.id().toString());
    envelope.put("eventType", EVENT_TYPE);
    envelope.put("schemaVersion", SCHEMA_VERSION);
    envelope.put("timestamp", evento.ocorridoEm().toString());
    envelope.put("source", SOURCE);
    envelope.put("aggregateId", evento.eventoId().toString());
    envelope.set("payload", payload);
    return json.writeValueAsString(envelope);
  }
}
