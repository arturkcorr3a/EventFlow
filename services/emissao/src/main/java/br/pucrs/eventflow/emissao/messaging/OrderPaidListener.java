package br.pucrs.eventflow.emissao.messaging;

import br.pucrs.eventflow.emissao.application.EmissaoIngressosService;
import br.pucrs.eventflow.emissao.domain.ItemPedidoPago;
import br.pucrs.eventflow.emissao.domain.MensagemInvalidaException;
import br.pucrs.eventflow.emissao.domain.PedidoPago;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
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
 * Consumes {@code order.paid} from {@code checkout.pedidos} and issues the tickets of the order
 * (US-34, design D2). Other event types of the topic are ignored.
 *
 * <p>The container commits the offset of a record once this method returns, which happens only
 * after the transaction of the issue committed. A message that breaks the contract throws {@link
 * MensagemInvalidaException}, which goes straight to the dead letter topic.
 */
@Component
class OrderPaidListener {

  static final String TOPIC = "checkout.pedidos";
  static final String ORDER_PAID = "order.paid";
  static final int SCHEMA_VERSION = 1;

  private static final Logger LOG = LoggerFactory.getLogger(OrderPaidListener.class);

  private final EmissaoIngressosService emissao;
  private final JsonMapper json;

  OrderPaidListener(EmissaoIngressosService emissao, JsonMapper json) {
    this.emissao = emissao;
    this.json = json;
  }

  // idIsGroup = false: the consumer group is spring.kafka.consumer.group-id ("emissao"), not the
  // id.
  @KafkaListener(id = "order-paid", idIsGroup = false, topics = TOPIC)
  void onMessage(ConsumerRecord<String, String> record) {
    JsonNode envelope = parse(record.value());
    String eventType = text(envelope, "eventType");
    if (!ORDER_PAID.equals(eventType)) {
      LOG.debug("Ignored {} at {}-{}@{}", eventType, TOPIC, record.partition(), record.offset());
      return;
    }
    int version = envelope.path("schemaVersion").asInt(-1);
    if (version != SCHEMA_VERSION) {
      throw new MensagemInvalidaException("order.paid schemaVersion " + version + " is unknown");
    }
    String eventId = required(envelope, "eventId");
    emissao.emitir(pedido(envelope.path("payload")), eventId, TOPIC);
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

  /** The paid order of the payload of order.paid (docs/estrutura-mensageria-kafka.md, 5.4). */
  static PedidoPago pedido(JsonNode payload) {
    if (!payload.isObject()) {
      throw new MensagemInvalidaException("order.paid has no payload");
    }
    JsonNode itens = payload.path("itens");
    List<ItemPedidoPago> items = null;
    if (itens.isArray()) {
      items = new ArrayList<>(itens.size());
      for (int i = 0; i < itens.size(); i++) {
        JsonNode item = itens.get(i);
        items.add(
            new ItemPedidoPago(
                uuid(item, "itemPedidoId"),
                uuid(item, "setorId"),
                text(item, "setorNome"),
                uuid(item, "assentoId"),
                text(item, "assentoRotulo"),
                money(item, "precoUnitario")));
      }
    }
    return new PedidoPago(
        uuid(payload, "pedidoId"),
        uuid(payload, "eventoId"),
        text(payload, "eventoNome"),
        instant(payload, "eventoDataHora"),
        text(payload, "eventoLocal"),
        uuid(payload, "clienteId"),
        text(payload, "clienteNome"),
        text(payload, "clienteEmail"),
        money(payload, "valorTotal"),
        items);
  }

  /** The text of a field, or null when it is missing or null. */
  static String text(JsonNode node, String field) {
    JsonNode value = node.path(field);
    return value.isMissingNode() || value.isNull() ? null : value.asString();
  }

  private static String required(JsonNode node, String field) {
    String value = text(node, field);
    if (value == null || value.isBlank()) {
      throw new MensagemInvalidaException("message has no " + field);
    }
    return value;
  }

  private static UUID uuid(JsonNode node, String field) {
    String value = text(node, field);
    try {
      return value == null ? null : UUID.fromString(value);
    } catch (IllegalArgumentException e) {
      throw new MensagemInvalidaException(field + " is not a UUID", e);
    }
  }

  private static BigDecimal money(JsonNode node, String field) {
    JsonNode value = node.path(field);
    if (value.isMissingNode() || value.isNull()) {
      return null;
    }
    if (!value.isNumber()) {
      throw new MensagemInvalidaException(field + " is not a number");
    }
    return value.decimalValue();
  }

  private static Instant instant(JsonNode node, String field) {
    String value = text(node, field);
    try {
      return value == null ? null : Instant.parse(value);
    } catch (DateTimeParseException e) {
      throw new MensagemInvalidaException(field + " is not an ISO 8601 instant", e);
    }
  }
}
