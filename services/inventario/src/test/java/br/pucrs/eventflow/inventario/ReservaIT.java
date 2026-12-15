package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Scenarios of the reserva-assentos spec over HTTP, with PostgreSQL and real signed tokens. */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class ReservaIT extends IntegrationTestSupport {

  private final UUID cliente = UUID.randomUUID();

  @Test
  void severalFreeSeatsAreReservedTogether() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "NUMERADO", 10);
    List<UUID> assentos = assentos(setor, 3);
    final UUID lote = loteOnSale(setor, 1, "250.00", 10);

    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(evento, assentos, Map.of()), cliente);

    assertThat(response.statusCode()).isEqualTo(201);
    JsonNode body = json(response);
    assertThat(response.headers().firstValue("Location"))
        .contains("/api/inventario/reservas/" + body.path("id").asString());
    assertThat(body.path("estado").asString()).isEqualTo("ATIVA");
    assertThat(body.path("itens").size()).isEqualTo(3);
    assertThat(body.path("valorTotal").decimalValue()).isEqualByComparingTo("750.00");
    assertThat(assentos).allSatisfy(id -> assertThat(estadoAssento(id)).isEqualTo("RESERVADO"));
    assertThat(disponivel(lote)).isEqualTo(7);
  }

  @Test
  void oneTakenSeatReservesNothing() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "NUMERADO", 10);
    List<UUID> assentos = assentos(setor, 3);
    final UUID lote = loteOnSale(setor, 1, "250.00", 10);
    setEstadoAssento(assentos.get(1), "RESERVADO");

    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(evento, assentos, Map.of()), cliente);

    assertThat(response.statusCode()).isEqualTo(409);
    JsonNode body = json(response);
    assertThat(body.path("assentosEmConflito").size()).isEqualTo(1);
    assertThat(body.path("assentosEmConflito").get(0).asString())
        .isEqualTo(assentos.get(1).toString());
    assertThat(estadoAssento(assentos.get(0))).isEqualTo("LIVRE");
    assertThat(estadoAssento(assentos.get(2))).isEqualTo("LIVRE");
    assertThat(reservasDoEvento(evento)).isZero();
    assertThat(disponivel(lote)).isEqualTo(10);
    assertThat(outboxDoEvento(evento)).isZero();
  }

  @Test
  void soldSeatIsConflict() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "NUMERADO", 10);
    UUID assento = assentos(setor, 1).get(0);
    loteOnSale(setor, 1, "250.00", 10);
    setEstadoAssento(assento, "VENDIDO");

    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(evento, List.of(assento), Map.of()), cliente);

    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(json(response).path("assentosEmConflito").get(0).asString())
        .isEqualTo(assento.toString());
  }

  @Test
  void reservationExpiresTenMinutesAfterItsCreation() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "PISTA", 10);
    loteOnSale(setor, 1, "90.00", 10);

    JsonNode body =
        json(
            post(
                "/api/inventario/reservas",
                reservaBody(evento, List.of(), Map.of(setor, 1)),
                cliente));

    Instant criadaEm = Instant.parse(body.path("criadaEm").asString());
    Instant expiraEm = Instant.parse(body.path("expiraEm").asString());
    assertThat(Duration.between(criadaEm, expiraEm)).isEqualTo(Duration.ofMinutes(10));
    assertThat(criadaEm).isEqualTo(CLOCK.instant());
    Map<String, Object> row =
        JDBC.sql(
                "SELECT expira_em - criada_em = interval '10 minutes' AS ok"
                    + " FROM reserva WHERE id = :id")
            .param("id", UUID.fromString(body.path("id").asString()))
            .query()
            .singleRow();
    assertThat(row.get("ok")).isEqualTo(true);
  }

  @Test
  void standingPlacesDecrementTheBatch() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "PISTA", 5);
    UUID lote = loteOnSale(setor, 1, "90.00", 5);

    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(evento, List.of(), Map.of(setor, 2)), cliente);

    assertThat(response.statusCode()).isEqualTo(201);
    JsonNode itens = json(response).path("itens");
    assertThat(itens.size()).isEqualTo(2);
    assertThat(itens).allSatisfy(item -> assertThat(item.path("assentoId").isNull()).isTrue());
    assertThat(disponivel(lote)).isEqualTo(3);
  }

  @Test
  void standingSectorWithoutEnoughPlacesIsConflict() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "PISTA", 5);
    UUID lote = loteOnSale(setor, 1, "90.00", 2);

    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(evento, List.of(), Map.of(setor, 3)), cliente);

    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(json(response).path("setoresSemDisponibilidade").get(0).asString())
        .isEqualTo(setor.toString());
    assertThat(disponivel(lote)).isEqualTo(2);
  }

  @Test
  void soldOutBatchGivesWayToTheNextOne() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "PISTA", 11);
    UUID primeiro = loteOnSale(setor, 1, "90.00", 1);
    UUID segundo = loteOnSale(setor, 2, "120.00", 10);

    JsonNode itens =
        json(post(
                "/api/inventario/reservas",
                reservaBody(evento, List.of(), Map.of(setor, 2)),
                cliente))
            .path("itens");

    assertThat(itens.size()).isEqualTo(2);
    assertThat(
            List.of(itens.get(0).path("loteId").asString(), itens.get(1).path("loteId").asString()))
        .containsExactlyInAnyOrder(primeiro.toString(), segundo.toString());
    assertThat(
            List.of(
                itens.get(0).path("precoUnitario").doubleValue(),
                itens.get(1).path("precoUnitario").doubleValue()))
        .containsExactlyInAnyOrder(90.0, 120.0);
    assertThat(disponivel(primeiro)).isZero();
    assertThat(disponivel(segundo)).isEqualTo(9);
  }

  @Test
  void batchOutsideItsSalePeriodIsNotUsed() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "PISTA", 10);
    lote(
        setor,
        1,
        "90.00",
        10,
        CLOCK.instant().minus(Duration.ofDays(5)),
        CLOCK.instant().minusSeconds(1));

    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(evento, List.of(), Map.of(setor, 1)), cliente);

    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(json(response).path("setoresSemDisponibilidade").get(0).asString())
        .isEqualTo(setor.toString());
  }

  @Test
  void draftEventIsUnprocessable() throws Exception {
    UUID evento = evento("RASCUNHO", CLOCK.instant().minus(Duration.ofDays(1)));
    UUID setor = setor(evento, "NUMERADO", 10);
    UUID assento = assentos(setor, 1).get(0);
    loteOnSale(setor, 1, "250.00", 10);

    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(evento, List.of(assento), Map.of()), cliente);

    assertThat(response.statusCode()).isEqualTo(422);
    assertThat(estadoAssento(assento)).isEqualTo("LIVRE");
  }

  @Test
  void salesNotOpenYetIsUnprocessable() throws Exception {
    UUID evento = evento("PUBLICADO", CLOCK.instant().plus(Duration.ofHours(1)));
    UUID setor = setor(evento, "PISTA", 10);
    loteOnSale(setor, 1, "90.00", 10);

    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(evento, List.of(), Map.of(setor, 1)), cliente);

    assertThat(response.statusCode()).isEqualTo(422);
  }

  @Test
  void seatOfAnotherEventIsUnprocessable() throws Exception {
    UUID evento = eventoOnSale();
    UUID outroEvento = eventoOnSale();
    UUID setorOutro = setor(outroEvento, "NUMERADO", 10);
    UUID assentoOutro = assentos(setorOutro, 1).get(0);
    loteOnSale(setorOutro, 1, "250.00", 10);

    HttpResponse<String> response =
        post(
            "/api/inventario/reservas",
            reservaBody(evento, List.of(assentoOutro), Map.of()),
            cliente);

    assertThat(response.statusCode()).isEqualTo(422);
    assertThat(estadoAssento(assentoOutro)).isEqualTo("LIVRE");
  }

  @Test
  void requestWithoutPlacesIsBadRequest() throws Exception {
    HttpResponse<String> response =
        post("/api/inventario/reservas", reservaBody(eventoOnSale(), List.of(), Map.of()), cliente);

    assertThat(response.statusCode()).isEqualTo(400);
  }

  @Test
  void unknownEventIsNotFound() throws Exception {
    HttpResponse<String> response =
        post(
            "/api/inventario/reservas",
            reservaBody(UUID.randomUUID(), List.of(), Map.of(UUID.randomUUID(), 1)),
            cliente);

    assertThat(response.statusCode()).isEqualTo(404);
  }

  @Test
  void requestWithoutTokenIsUnauthorized() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "NUMERADO", 10);
    UUID assento = assentos(setor, 1).get(0);
    loteOnSale(setor, 1, "250.00", 10);

    HttpResponse<String> response =
        send(
            request("/api/inventario/reservas", null)
                .header("Content-Type", "application/json")
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        reservaBody(evento, List.of(assento), Map.of()))));

    assertThat(response.statusCode()).isEqualTo(401);
    assertThat(estadoAssento(assento)).isEqualTo("LIVRE");
  }

  @Test
  void ownerReadsTheReservationAndOthersAreForbidden() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "PISTA", 10);
    loteOnSale(setor, 1, "90.00", 10);
    String id =
        json(post(
                "/api/inventario/reservas",
                reservaBody(evento, List.of(), Map.of(setor, 2)),
                cliente))
            .path("id")
            .asString();

    HttpResponse<String> asOwner = get("/api/inventario/reservas/" + id, cliente);
    HttpResponse<String> asOther = get("/api/inventario/reservas/" + id, UUID.randomUUID());
    HttpResponse<String> missing = get("/api/inventario/reservas/" + UUID.randomUUID(), cliente);

    assertThat(asOwner.statusCode()).isEqualTo(200);
    JsonNode body = json(asOwner);
    assertThat(body.path("estado").asString()).isEqualTo("ATIVA");
    assertThat(body.path("itens").size()).isEqualTo(2);
    assertThat(body.path("valorTotal").decimalValue()).isEqualByComparingTo("180.00");
    assertThat(asOther.statusCode()).isEqualTo(403);
    assertThat(missing.statusCode()).isEqualTo(404);
  }
}
