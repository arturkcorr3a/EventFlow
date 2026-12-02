package br.pucrs.eventflow.emissao.messaging;

import br.pucrs.eventflow.emissao.application.NotificacaoService;
import br.pucrs.eventflow.emissao.domain.MensagemInvalidaException;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consumes {@code ticket.issued} from {@code emissao.ingressos} and registers the receipt e-mail of
 * the order (US-36, design D2). The e-mail is sent by a worker, so an e-mail server that is down
 * never holds this consumer. Other event types are ignored; a message that breaks the contract goes
 * straight to the dead letter topic.
 */
@Component
class TicketIssuedListener {

  static final String TOPIC = "emissao.ingressos";
  static final String TICKET_ISSUED = "ticket.issued";
  static final int SCHEMA_VERSION = 1;

  private static final Logger LOG = LoggerFactory.getLogger(TicketIssuedListener.class);

  private final NotificacaoService notificacoes;
  private final JsonMapper json;

  TicketIssuedListener(NotificacaoService notificacoes, JsonMapper json) {
    this.notificacoes = notificacoes;
    this.json = json;
  }

  // idIsGroup = false: the consumer group is spring.kafka.consumer.group-id ("emissao"), not the
  // id.
  @KafkaListener(id = "ticket-issued", idIsGroup = false, topics = TOPIC)
  void onMessage(ConsumerRecord<String, String> record) {
    JsonNode envelope = parse(record.value());
    String eventType = OrderPaidListener.text(envelope, "eventType");
    if (!TICKET_ISSUED.equals(eventType)) {
      LOG.debug("Ignored {} at {}-{}@{}", eventType, TOPIC, record.partition(), record.offset());
      return;
    }
    int version = envelope.path("schemaVersion").asInt(-1);
    if (version != SCHEMA_VERSION) {
      throw new MensagemInvalidaException("ticket.issued schemaVersion " + version + " is unknown");
    }
    JsonNode payload = envelope.path("payload");
    notificacoes.registrar(
        pedidoId(payload), required(payload, "clienteEmail"), required(envelope, "eventId"));
  }

  private JsonNode parse(String value) {
    if (value == null) {
      throw new MensagemInvalidaException("empty message");
    }
    try {
      return json.readTree(value);
    } catch (JacksonException e) {
      throw new MensagemInvalidaException("message is not JSON", e);
    }
  }

  private static UUID pedidoId(JsonNode payload) {
    String value = required(payload, "pedidoId");
    try {
      return UUID.fromString(value);
    } catch (IllegalArgumentException e) {
      throw new MensagemInvalidaException("pedidoId is not a UUID", e);
    }
  }

  private static String required(JsonNode node, String field) {
    String value = OrderPaidListener.text(node, field);
    if (value == null || value.isBlank()) {
      throw new MensagemInvalidaException("ticket.issued has no " + field);
    }
    return value.strip();
  }
}
