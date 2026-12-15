package br.pucrs.eventflow.telemetria.messaging;

import br.pucrs.eventflow.telemetria.domain.EstadoReserva;
import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoPublicado;
import br.pucrs.eventflow.telemetria.domain.EventoReserva;
import br.pucrs.eventflow.telemetria.domain.IngressosEmitidos;
import br.pucrs.eventflow.telemetria.domain.ItemIngressoEmitido;
import br.pucrs.eventflow.telemetria.domain.ItemPedidoPago;
import br.pucrs.eventflow.telemetria.domain.ItemReserva;
import br.pucrs.eventflow.telemetria.domain.PedidoPago;
import br.pucrs.eventflow.telemetria.domain.SetorPublicado;
import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import br.pucrs.eventflow.telemetria.domain.TipoNavegacao;
import br.pucrs.eventflow.telemetria.domain.TipoSetor;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Parses and validates the common Kafka envelope and each handled payload defined in
 * docs/estrutura-mensageria-kafka.md (§§4 and 5).
 */
@Component
class EnvelopeParser {

  private static final int SUPPORTED_SCHEMA_VERSION = 1;

  private final JsonMapper json;

  EnvelopeParser(JsonMapper json) {
    this.json = json;
  }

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
    JsonNode versionNode = root.get("schemaVersion");
    if (versionNode == null || !versionNode.isInt()) {
      throw new MensagemInvalidaException("schemaVersion must be an integer");
    }
    JsonNode payload = root.get("payload");
    if (payload == null || !payload.isObject()) {
      throw new MensagemInvalidaException("payload must be a JSON object");
    }
    return new Envelope(eventId, eventType, versionNode.asInt(), payload);
  }

  EventoNavegacao parseNavegacao(Envelope envelope) {
    requireSupportedVersion(envelope);
    JsonNode p = envelope.payload();
    try {
      return new EventoNavegacao(
          envelope.eventId(),
          requiredUuid(p, "eventoId"),
          requiredText(p, "sessaoId"),
          optionalUuid(p, "clienteId"),
          parseEnum(p, "tipo", TipoNavegacao.class),
          optionalUuid(p, "setorId"),
          requiredInstant(p, "ocorridoEm"));
    } catch (TelemetriaInvalidaException e) {
      throw new MensagemInvalidaException(e.getMessage(), e);
    }
  }

  EventoPublicado parseEventoPublicado(Envelope envelope) {
    requireSupportedVersion(envelope);
    JsonNode p = envelope.payload();
    JsonNode setoresNode = p.get("setores");
    if (setoresNode == null || !setoresNode.isArray()) {
      throw new MensagemInvalidaException("setores must be an array");
    }
    List<SetorPublicado> setores = new ArrayList<>();
    try {
      for (JsonNode s : setoresNode) {
        if (s == null || !s.isObject()) {
          throw new MensagemInvalidaException("Each setor must be a JSON object");
        }
        setores.add(
            new SetorPublicado(
                requiredUuid(s, "setorId"),
                requiredText(s, "nome"),
                parseEnum(s, "tipo", TipoSetor.class),
                requiredInt(s, "capacidade")));
      }
      return new EventoPublicado(
          requiredUuid(p, "eventoId"),
          requiredUuid(p, "organizadorUsuarioId"),
          requiredText(p, "nome"),
          requiredInstant(p, "dataHora"),
          requiredText(p, "local"),
          setores);
    } catch (TelemetriaInvalidaException e) {
      throw new MensagemInvalidaException(e.getMessage(), e);
    }
  }

  EventoReserva parseReserva(Envelope envelope) {
    requireSupportedVersion(envelope);
    JsonNode p = envelope.payload();
    JsonNode itensNode = p.get("itens");
    if (itensNode == null || !itensNode.isArray()) {
      throw new MensagemInvalidaException("itens must be an array");
    }
    List<ItemReserva> itens = new ArrayList<>();
    try {
      for (JsonNode item : itensNode) {
        if (item == null || !item.isObject()) {
          throw new MensagemInvalidaException("Each item must be a JSON object");
        }
        itens.add(
            new ItemReserva(
                requiredUuid(item, "setorId"),
                requiredUuid(item, "loteId"),
                optionalUuid(item, "assentoId"),
                requiredDecimal(item, "precoUnitario")));
      }
      return new EventoReserva(
          requiredUuid(p, "reservaId"),
          requiredUuid(p, "eventoId"),
          requiredUuid(p, "clienteId"),
          parseEnum(p, "estado", EstadoReserva.class),
          requiredInstant(p, "criadaEm"),
          requiredInstant(p, "expiraEm"),
          optionalInstant(p, "encerradaEm"),
          itens);
    } catch (TelemetriaInvalidaException e) {
      throw new MensagemInvalidaException(e.getMessage(), e);
    }
  }

  PedidoPago parsePedidoPago(Envelope envelope) {
    requireSupportedVersion(envelope);
    JsonNode p = envelope.payload();
    JsonNode itensNode = p.get("itens");
    if (itensNode == null || !itensNode.isArray()) {
      throw new MensagemInvalidaException("itens must be an array");
    }
    List<ItemPedidoPago> itens = new ArrayList<>();
    try {
      for (JsonNode item : itensNode) {
        if (item == null || !item.isObject()) {
          throw new MensagemInvalidaException("Each item must be a JSON object");
        }
        itens.add(
            new ItemPedidoPago(
                requiredUuid(item, "itemPedidoId"),
                requiredUuid(item, "setorId"),
                requiredText(item, "setorNome"),
                optionalUuid(item, "assentoId"),
                optionalText(item, "assentoRotulo"),
                requiredDecimal(item, "precoUnitario")));
      }
      return new PedidoPago(
          requiredUuid(p, "pedidoId"),
          requiredUuid(p, "reservaId"),
          requiredUuid(p, "eventoId"),
          requiredUuid(p, "clienteId"),
          requiredDecimal(p, "valorTotal"),
          requiredInstant(p, "pagoEm"),
          itens);
    } catch (TelemetriaInvalidaException e) {
      throw new MensagemInvalidaException(e.getMessage(), e);
    }
  }

  IngressosEmitidos parseIngressosEmitidos(Envelope envelope) {
    requireSupportedVersion(envelope);
    JsonNode p = envelope.payload();
    JsonNode ingressosNode = p.get("ingressos");
    if (ingressosNode == null || !ingressosNode.isArray()) {
      throw new MensagemInvalidaException("ingressos must be an array");
    }
    List<ItemIngressoEmitido> ingressos = new ArrayList<>();
    try {
      for (JsonNode item : ingressosNode) {
        if (item == null || !item.isObject()) {
          throw new MensagemInvalidaException("Each ingresso must be a JSON object");
        }
        ingressos.add(
            new ItemIngressoEmitido(
                requiredUuid(item, "ingressoId"),
                requiredUuid(item, "itemPedidoId"),
                requiredUuid(item, "setorId"),
                optionalUuid(item, "assentoId"),
                requiredText(item, "codigo")));
      }
      return new IngressosEmitidos(
          requiredUuid(p, "pedidoId"),
          requiredUuid(p, "eventoId"),
          requiredUuid(p, "clienteId"),
          requiredInstant(p, "emitidoEm"),
          ingressos);
    } catch (TelemetriaInvalidaException e) {
      throw new MensagemInvalidaException(e.getMessage(), e);
    }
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

  private static String optionalText(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || value.isNull()) {
      return null;
    }
    if (!value.isString()) {
      throw new MensagemInvalidaException("Field must be a string: " + field);
    }
    return value.asString();
  }

  private static UUID requiredUuid(JsonNode node, String field) {
    String raw = requiredText(node, field);
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException e) {
      throw new MensagemInvalidaException("Invalid UUID for field " + field + ": " + raw, e);
    }
  }

  private static UUID optionalUuid(JsonNode node, String field) {
    String raw = optionalText(node, field);
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException e) {
      throw new MensagemInvalidaException("Invalid UUID for field " + field + ": " + raw, e);
    }
  }

  private static Instant requiredInstant(JsonNode node, String field) {
    String raw = requiredText(node, field);
    try {
      return Instant.parse(raw);
    } catch (DateTimeParseException e) {
      throw new MensagemInvalidaException("Invalid timestamp for field " + field + ": " + raw, e);
    }
  }

  private static Instant optionalInstant(JsonNode node, String field) {
    String raw = optionalText(node, field);
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return Instant.parse(raw);
    } catch (DateTimeParseException e) {
      throw new MensagemInvalidaException("Invalid timestamp for field " + field + ": " + raw, e);
    }
  }

  private static int requiredInt(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isInt()) {
      throw new MensagemInvalidaException("Field must be an integer: " + field);
    }
    return value.asInt();
  }

  private static BigDecimal requiredDecimal(JsonNode node, String field) {
    JsonNode value = node.get(field);
    if (value == null || !value.isNumber()) {
      throw new MensagemInvalidaException("Field must be a number: " + field);
    }
    return value.decimalValue();
  }

  private static <E extends Enum<E>> E parseEnum(JsonNode node, String field, Class<E> enumType) {
    String raw = requiredText(node, field);
    try {
      return Enum.valueOf(enumType, raw);
    } catch (IllegalArgumentException e) {
      throw new MensagemInvalidaException("Invalid " + field + ": " + raw, e);
    }
  }

  record Envelope(UUID eventId, String eventType, int schemaVersion, JsonNode payload) {}
}
