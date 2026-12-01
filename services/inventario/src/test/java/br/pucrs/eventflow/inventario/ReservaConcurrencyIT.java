package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/**
 * Scenarios "500 requisições para o mesmo assento" and "Disputa pelos últimos lugares de pista" of
 * the reserva-assentos spec: concurrent HTTP requests, all released at the same instant.
 */
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class ReservaConcurrencyIT extends IntegrationTestSupport {

  @Test
  void fiveHundredRequestsForTheSameSeatCreateExactlyOneReservation() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "NUMERADO", 1);
    UUID assento = assentos(setor, 1).get(0);
    loteOnSale(setor, 1, "250.00", 1);

    List<Integer> statuses = concurrently(500, reservaBody(evento, List.of(assento), Map.of()));

    assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
    assertThat(statuses).filteredOn(status -> status == 409).hasSize(499);
    assertThat(reservasDoEvento(evento)).isEqualTo(1);
    assertThat(
            JDBC.sql("SELECT count(*) FROM reserva_item WHERE assento_id = :id")
                .param("id", assento)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(estadoAssento(assento)).isEqualTo("RESERVADO");
  }

  @Test
  void fiftyRequestsForFiveStandingPlacesCreateFiveReservations() throws Exception {
    UUID evento = eventoOnSale();
    UUID setor = setor(evento, "PISTA", 5);
    UUID lote = loteOnSale(setor, 1, "90.00", 5);

    List<Integer> statuses = concurrently(50, reservaBody(evento, List.of(), Map.of(setor, 1)));

    assertThat(statuses).filteredOn(status -> status == 201).hasSize(5);
    assertThat(statuses).filteredOn(status -> status == 409).hasSize(45);
    assertThat(reservasDoEvento(evento)).isEqualTo(5);
    assertThat(disponivel(lote)).isZero();
  }

  /** Sends the same body from {@code n} different customers at once and returns the statuses. */
  private static List<Integer> concurrently(int n, String body) throws Exception {
    List<UUID> clientes = new ArrayList<>();
    for (int i = 0; i < n; i++) {
      clientes.add(UUID.randomUUID());
    }
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<HttpResponse<String>>> responses = new ArrayList<>();
      for (UUID cliente : clientes) {
        String token = token(cliente);
        responses.add(
            executor.submit(
                () -> {
                  start.await();
                  return send(
                      request("/api/inventario/reservas", null)
                          .header("Authorization", "Bearer " + token)
                          .header("Content-Type", "application/json")
                          .POST(HttpRequest.BodyPublishers.ofString(body)));
                }));
      }
      start.countDown();
      List<Integer> statuses = new ArrayList<>();
      for (Future<HttpResponse<String>> response : responses) {
        statuses.add(response.get().statusCode());
      }
      return statuses;
    }
  }
}
