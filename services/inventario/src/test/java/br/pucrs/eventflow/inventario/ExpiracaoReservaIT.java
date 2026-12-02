package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * Expiration scenarios of the reserva-assentos spec (US-24), with the 10 minutes simulated by the
 * {@link MutableClock} of the service and the worker running every 100 ms.
 */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class ExpiracaoReservaIT extends IntegrationTestSupport {

  /** Enough runs of the worker (every 100 ms) to have expired anything it was going to. */
  private static final Duration SEVERAL_RUNS = Duration.ofMillis(600);

  @Test
  void overdueReservationExpiresAndGivesThePlacesBack() throws Exception {
    UUID evento = eventoOnSale();
    UUID numerado = setor(evento, "NUMERADO", 10);
    List<UUID> assentos = assentos(numerado, 2);
    final UUID loteNumerado = loteOnSale(numerado, 1, "250.00", 10);
    UUID pista = setor(evento, "PISTA", 10);
    final UUID lotePista = loteOnSale(pista, 1, "90.00", 10);
    UUID reserva = reserve(evento, assentos, Map.of(pista, 1));

    CLOCK.advance(Duration.ofMinutes(9).plusSeconds(59));
    Thread.sleep(SEVERAL_RUNS.toMillis());

    assertThat(estadoReserva(reserva)).isEqualTo("ATIVA");
    assertThat(assentos).allSatisfy(id -> assertThat(estadoAssento(id)).isEqualTo("RESERVADO"));

    CLOCK.advance(Duration.ofSeconds(1));
    await("the reservation to expire", () -> "EXPIRADA".equals(estadoReserva(reserva)));

    assertThat(assentos).allSatisfy(id -> assertThat(estadoAssento(id)).isEqualTo("LIVRE"));
    assertThat(disponivel(loteNumerado)).isEqualTo(10);
    assertThat(disponivel(lotePista)).isEqualTo(10);
    assertThat(
            JDBC.sql("SELECT encerrada_em IS NOT NULL FROM reserva WHERE id = :id")
                .param("id", reserva)
                .query(Boolean.class)
                .single())
        .isTrue();
    assertThat(outboxRows(reserva, "reservation.expired")).isEqualTo(1);
  }

  @Test
  void expirationIsPublishedToKafka() throws Exception {
    UUID evento = eventoOnSale();
    UUID pista = setor(evento, "PISTA", 10);
    loteOnSale(pista, 1, "90.00", 10);
    UUID reserva = reserve(evento, List.of(), Map.of(pista, 2));

    CLOCK.advance(Duration.ofMinutes(10));

    JsonNode envelope =
        JSON.readTree(readMessage(reserva.toString(), "reservation.expired").value());
    JsonNode payload = envelope.path("payload");
    assertThat(payload.path("reservaId").asString()).isEqualTo(reserva.toString());
    assertThat(payload.path("estado").asString()).isEqualTo("EXPIRADA");
    assertThat(payload.path("encerradaEm").isNull()).isFalse();
    assertThat(payload.path("itens").size()).isEqualTo(2);
  }

  @Test
  void expiredSeatsCanBeReservedAgain() throws Exception {
    UUID evento = eventoOnSale();
    UUID numerado = setor(evento, "NUMERADO", 10);
    List<UUID> assentos = assentos(numerado, 1);
    loteOnSale(numerado, 1, "250.00", 10);
    UUID reserva = reserve(evento, assentos, Map.of());

    CLOCK.advance(Duration.ofMinutes(10));
    await("the reservation to expire", () -> "EXPIRADA".equals(estadoReserva(reserva)));

    assertThat(
            post(
                    "/api/inventario/reservas",
                    reservaBody(evento, assentos, Map.of()),
                    UUID.randomUUID())
                .statusCode())
        .isEqualTo(201);
  }

  @Test
  void restartedServiceExpiresWhatWasDueWhileItWasDown() throws Exception {
    UUID evento = eventoOnSale();
    UUID numerado = setor(evento, "NUMERADO", 10);
    List<UUID> assentos = assentos(numerado, 1);
    loteOnSale(numerado, 1, "250.00", 10);
    UUID reserva = reserve(evento, assentos, Map.of());

    // A new process, which never saw the reservation being created, starts after the deadline.
    // The clock of SERVICE stays before the deadline, so only the new instance can expire it.
    MutableClock afterDeadline = new MutableClock(CLOCK.instant().plus(Duration.ofMinutes(10)));
    try (ConfigurableApplicationContext restarted = startService(afterDeadline)) {
      await("the restarted service to expire it", () -> "EXPIRADA".equals(estadoReserva(reserva)));
    }

    assertThat(estadoAssento(assentos.get(0))).isEqualTo("LIVRE");
    assertThat(outboxRows(reserva, "reservation.expired")).isEqualTo(1);
  }

  @Test
  void reservationIsExpiredOnlyOnce() throws Exception {
    UUID evento = eventoOnSale();
    UUID pista = setor(evento, "PISTA", 10);
    UUID lote = loteOnSale(pista, 1, "90.00", 10);
    UUID reserva = reserve(evento, List.of(), Map.of(pista, 3));

    // Two instances scan at the same time; SKIP LOCKED keeps them from expiring it twice.
    MutableClock otherClock = new MutableClock(CLOCK.instant().plus(Duration.ofMinutes(10)));
    try (ConfigurableApplicationContext other = startService(otherClock)) {
      CLOCK.advance(Duration.ofMinutes(10));
      await("the reservation to expire", () -> "EXPIRADA".equals(estadoReserva(reserva)));
      Thread.sleep(SEVERAL_RUNS.toMillis());
    }

    assertThat(outboxRows(reserva, "reservation.expired")).isEqualTo(1);
    assertThat(disponivel(lote)).isEqualTo(10);
  }

  private static UUID reserve(UUID evento, List<UUID> assentos, Map<UUID, Integer> pista)
      throws Exception {
    JsonNode body =
        json(
            post(
                "/api/inventario/reservas",
                reservaBody(evento, assentos, pista),
                UUID.randomUUID()));
    assertThat(Instant.parse(body.path("expiraEm").asString()))
        .isEqualTo(CLOCK.instant().plus(Duration.ofMinutes(10)));
    return UUID.fromString(body.path("id").asString());
  }
}
