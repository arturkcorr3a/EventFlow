package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Cancellation scenarios of the reserva-assentos spec (US-25), over HTTP. */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class CancelamentoReservaIT extends IntegrationTestSupport {

  private final UUID cliente = UUID.randomUUID();

  @Test
  void ownerCancelsAndThePlacesGoBackOnSale() throws Exception {
    UUID evento = eventoOnSale();
    UUID numerado = setor(evento, "NUMERADO", 10);
    List<UUID> assentos = assentos(numerado, 2);
    final UUID loteNumerado = loteOnSale(numerado, 1, "250.00", 10);
    UUID pista = setor(evento, "PISTA", 10);
    final UUID lotePista = loteOnSale(pista, 1, "90.00", 10);
    UUID reserva = reserve(evento, assentos, Map.of(pista, 1));

    HttpResponse<String> response = cancel(reserva, cliente);

    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode body = json(response);
    assertThat(body.path("estado").asString()).isEqualTo("CANCELADA");
    assertThat(body.path("encerradaEm").isNull()).isFalse();
    assertThat(estadoReserva(reserva)).isEqualTo("CANCELADA");
    assertThat(assentos).allSatisfy(id -> assertThat(estadoAssento(id)).isEqualTo("LIVRE"));
    assertThat(disponivel(loteNumerado)).isEqualTo(10);
    assertThat(disponivel(lotePista)).isEqualTo(10);
    assertThat(outboxRows(reserva, "reservation.cancelled")).isEqualTo(1);
    assertThat(
            post(
                    "/api/inventario/reservas",
                    reservaBody(evento, assentos, Map.of()),
                    UUID.randomUUID())
                .statusCode())
        .isEqualTo(201);
  }

  @Test
  void cancellationIsPublishedToKafka() throws Exception {
    UUID evento = eventoOnSale();
    UUID pista = setor(evento, "PISTA", 10);
    loteOnSale(pista, 1, "90.00", 10);
    UUID reserva = reserve(evento, List.of(), Map.of(pista, 1));

    cancel(reserva, cliente);

    JsonNode payload =
        JSON.readTree(readMessage(reserva.toString(), "reservation.cancelled").value())
            .path("payload");
    assertThat(payload.path("estado").asString()).isEqualTo("CANCELADA");
    assertThat(payload.path("encerradaEm").isNull()).isFalse();
  }

  @Test
  void anotherUserIsForbiddenAndNothingChanges() throws Exception {
    UUID evento = eventoOnSale();
    UUID numerado = setor(evento, "NUMERADO", 10);
    UUID assento = assentos(numerado, 1).get(0);
    loteOnSale(numerado, 1, "250.00", 10);
    UUID reserva = reserve(evento, List.of(assento), Map.of());

    assertThat(cancel(reserva, UUID.randomUUID()).statusCode()).isEqualTo(403);
    assertThat(estadoReserva(reserva)).isEqualTo("ATIVA");
    assertThat(estadoAssento(assento)).isEqualTo("RESERVADO");
  }

  @Test
  void paidReservationIsConflict() throws Exception {
    UUID evento = eventoOnSale();
    UUID numerado = setor(evento, "NUMERADO", 10);
    UUID assento = assentos(numerado, 1).get(0);
    loteOnSale(numerado, 1, "250.00", 10);
    UUID reserva = reserve(evento, List.of(assento), Map.of());
    // order.paid is consumed only from US-32; the paid state is set directly.
    JDBC.sql("UPDATE reserva SET estado = 'CONFIRMADA' WHERE id = :id")
        .param("id", reserva)
        .update();
    setEstadoAssento(assento, "VENDIDO");

    assertThat(cancel(reserva, cliente).statusCode()).isEqualTo(409);
    assertThat(estadoReserva(reserva)).isEqualTo("CONFIRMADA");
    assertThat(estadoAssento(assento)).isEqualTo("VENDIDO");
  }

  @Test
  void expiredReservationIsConflict() throws Exception {
    UUID evento = eventoOnSale();
    UUID pista = setor(evento, "PISTA", 10);
    loteOnSale(pista, 1, "90.00", 10);
    UUID reserva = reserve(evento, List.of(), Map.of(pista, 1));
    CLOCK.advance(Duration.ofMinutes(10));
    await("the reservation to expire", () -> "EXPIRADA".equals(estadoReserva(reserva)));

    assertThat(cancel(reserva, cliente).statusCode()).isEqualTo(409);
    assertThat(outboxRows(reserva, "reservation.cancelled")).isZero();
  }

  @Test
  void repeatedCancellationIsConflictAndWritesNoNewEvent() throws Exception {
    UUID evento = eventoOnSale();
    UUID pista = setor(evento, "PISTA", 10);
    UUID lote = loteOnSale(pista, 1, "90.00", 10);
    UUID reserva = reserve(evento, List.of(), Map.of(pista, 2));

    assertThat(cancel(reserva, cliente).statusCode()).isEqualTo(200);
    assertThat(cancel(reserva, cliente).statusCode()).isEqualTo(409);

    assertThat(outboxRows(reserva, "reservation.cancelled")).isEqualTo(1);
    assertThat(disponivel(lote)).isEqualTo(10);
  }

  @Test
  void missingReservationIsNotFound() throws Exception {
    assertThat(cancel(UUID.randomUUID(), cliente).statusCode()).isEqualTo(404);
  }

  private UUID reserve(UUID evento, List<UUID> assentos, Map<UUID, Integer> pista)
      throws Exception {
    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(evento, assentos, pista), cliente);
    assertThat(response.statusCode()).isEqualTo(201);
    return UUID.fromString(json(response).path("id").asString());
  }

  private static HttpResponse<String> cancel(UUID reserva, UUID user) throws Exception {
    return send(
        request("/api/inventario/reservas/" + reserva + "/cancelamento", user)
            .POST(HttpRequest.BodyPublishers.noBody()));
  }
}
