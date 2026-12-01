package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Outbox message of {@code reservation.created}, {@code reservation.expired} and {@code
 * reservation.cancelled}, with the payload of section 5.2 of docs/estrutura-mensageria-kafka.md.
 * The three types share it, so that the seat map knows which places changed in any of them. Built
 * like the {@code event.published} payload of US-18: identifiers and instants as ISO 8601 text.
 */
public final class ReservaEventPayload {

  /** Type of the aggregate in the outbox; the publisher maps it to inventario.reservas. */
  public static final String AGREGADO_TIPO = "RESERVA";

  private ReservaEventPayload() {}

  /** The outbox message of {@code tipoEvento} describing the reservation in its current state. */
  public static NovaMensagem message(Reserva reserva, String tipoEvento) {
    return new NovaMensagem(AGREGADO_TIPO, reserva.id(), tipoEvento, payload(reserva));
  }

  /** The payload; {@code encerradaEm} and the seat of a standing place are null. */
  static Map<String, Object> payload(Reserva reserva) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("reservaId", reserva.id().toString());
    payload.put("eventoId", reserva.eventoId().toString());
    payload.put("clienteId", reserva.clienteId().toString());
    payload.put("estado", reserva.estado().name());
    payload.put("criadaEm", text(reserva.criadaEm()));
    payload.put("expiraEm", text(reserva.expiraEm()));
    payload.put("encerradaEm", text(reserva.encerradaEm()));
    List<Map<String, Object>> itens =
        reserva.itens().stream().map(ReservaEventPayload::item).toList();
    payload.put("itens", itens);
    return payload;
  }

  private static Map<String, Object> item(ReservaItem item) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("setorId", item.setorId().toString());
    m.put("loteId", item.loteId().toString());
    m.put("assentoId", text(item.assentoId()));
    m.put("precoUnitario", item.precoUnitario());
    return m;
  }

  private static String text(Instant instant) {
    return instant == null ? null : instant.toString();
  }

  private static String text(UUID id) {
    return id == null ? null : id.toString();
  }
}
