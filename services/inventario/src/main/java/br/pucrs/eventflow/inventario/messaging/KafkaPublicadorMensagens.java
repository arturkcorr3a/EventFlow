package br.pucrs.eventflow.inventario.messaging;

import br.pucrs.eventflow.inventario.application.MensagemOutbox;
import br.pucrs.eventflow.inventario.application.PublicadorMensagens;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Publishes outbox rows to Kafka with the common envelope of docs/estrutura-mensageria-kafka.md
 * (section 4), keyed by the aggregate id.
 */
@Component
class KafkaPublicadorMensagens implements PublicadorMensagens {

  static final String SOURCE = "inventario";
  static final int SCHEMA_VERSION = 1;
  static final long TIMEOUT_SECONDS = 10;

  /** Topic of each aggregate type (modelo de mensageria, section 3). */
  private static final Map<String, String> TOPICS =
      Map.of("EVENTO", "inventario.eventos", "RESERVA", "inventario.reservas");

  private final KafkaTemplate<String, String> kafka;
  private final JsonMapper json;

  KafkaPublicadorMensagens(KafkaTemplate<String, String> kafka, JsonMapper json) {
    this.kafka = kafka;
    this.json = json;
  }

  @Override
  public void publicar(MensagemOutbox m) {
    String topic = TOPICS.get(m.agregadoTipo());
    if (topic == null) {
      throw new IllegalStateException("No topic for aggregate type " + m.agregadoTipo());
    }
    try {
      kafka
          .send(topic, m.agregadoId().toString(), envelope(m))
          .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while publishing " + m.id(), e);
    } catch (ExecutionException | TimeoutException e) {
      throw new IllegalStateException("Kafka did not confirm message " + m.id(), e);
    }
  }

  /** The JSON envelope of a message; public to the package so the contract is testable. */
  String envelope(MensagemOutbox m) {
    ObjectNode envelope = json.createObjectNode();
    envelope.put("eventId", m.id().toString());
    envelope.put("eventType", m.tipoEvento());
    envelope.put("schemaVersion", SCHEMA_VERSION);
    envelope.put("timestamp", m.criadoEm().toString());
    envelope.put("source", SOURCE);
    envelope.put("aggregateId", m.agregadoId().toString());
    JsonNode payload = json.readTree(m.payload());
    envelope.set("payload", payload);
    return json.writeValueAsString(envelope);
  }
}
