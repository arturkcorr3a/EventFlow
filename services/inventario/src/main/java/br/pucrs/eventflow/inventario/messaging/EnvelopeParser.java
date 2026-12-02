package br.pucrs.eventflow.inventario.messaging;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the common envelope and the payload fields this service uses, as defined in
 * docs/estrutura-mensageria-kafka.md (sections 4 and 5.4). Fields it does not use are ignored, so
 * producers can add optional fields (US-32, design D8).
 */
@Component
class EnvelopeParser {

  static final int SUPPORTED_SCHEMA_VERSION = 1;

  private final JsonMapper json;

  EnvelopeParser(JsonMapper json) {
    this.json = json;
  }

  /**
   * The envelope of a message.
   *
   * @throws MensagemInvalidaException when the body is not a valid envelope
   */
  Envelope parseEnvelope(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new MensagemInvalidaException("Message body is empty");
    }
    JsonNode root;
    try {
      root = json.readTree(raw);
    } catch (JacksonException e) {
      throw new MensagemInvalidaException("Malformed JSON message", e);
    }
    if (root == null || !root.isObject()) {
      throw new MensagemInvalidaException("Envelope must be a JSON object");
    }
    UUID eventId = requiredUuid(root, "eventId");
    String eventType = requiredText(root, "eventType");
    JsonNode version = root.get("schemaVersion");
    if (version == null || !version.isInt()) {
      throw new MensagemInvalidaException("schemaVersion must be an integer");
    }
    JsonNode payload = root.get("payload");
    if (payload == null || !payload.isObject()) {
      throw new MensagemInvalidaException("payload must be a JSON object");
    }
    return new Envelope(eventId, eventType, version.asInt(), payload);
  }

  /** The order and reservation of an {@code order.paid} event (section 5.4). */
  PedidoPago pedidoPago(Envelope envelope) {
    requireSupportedVersion(envelope);
    JsonNode payload = envelope.payload();
    return new PedidoPago(
        requiredUuid(payload, "pedidoId"),
        requiredUuid(payload, "reservaId"),
        requiredInstant(payload, "pagoEm"));
  }

  private static void requireSupportedVersion(Envelope envelope) {
    if (envelope.schemaVersion() != SUPPORTED_SCHEMA_VERSION) {
      throw new MensagemInvalidaException(
          "Unsupported schemaVersion " + envelope.schemaVersion() + " for " + envelope.eventType());
    }
  }

  private static String requiredText(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isString() || value.asString().isBlank()) {
      throw new MensagemInvalidaException("Missing or blank field: " + field);
    }
    return value.asString();
  }

  private static Instant requiredInstant(JsonNode node, String field) {
    String raw = requiredText(node, field);
    try {
      return Instant.parse(raw);
    } catch (DateTimeParseException e) {
      throw new MensagemInvalidaException("Invalid instant for field " + field + ": " + raw, e);
    }
  }

  private static UUID requiredUuid(JsonNode node, String field) {
    String raw = requiredText(node, field);
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException e) {
      throw new MensagemInvalidaException("Invalid UUID for field " + field + ": " + raw, e);
    }
  }

  /** The common envelope (section 4). */
  record Envelope(UUID eventId, String eventType, int schemaVersion, JsonNode payload) {}

  /**
   * The fields of {@code order.paid} the Inventário uses; {@code pagoEm} judges the deadline of the
   * reservation (US-30, design D2).
   */
  record PedidoPago(UUID pedidoId, UUID reservaId, Instant pagoEm) {}
}
