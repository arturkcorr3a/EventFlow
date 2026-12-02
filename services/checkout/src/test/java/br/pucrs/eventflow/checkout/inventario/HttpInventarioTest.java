package br.pucrs.eventflow.checkout.inventario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.checkout.application.Inventario;
import br.pucrs.eventflow.checkout.application.InventarioIndisponivelException;
import br.pucrs.eventflow.checkout.application.ReservaDeOutroUsuarioException;
import br.pucrs.eventflow.checkout.application.ReservaNaoEncontradaException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Mapping of the answers of the Inventário (US-27, design D8), against a local HTTP server. */
class HttpInventarioTest {

  static final UUID RESERVA = UUID.randomUUID();
  static final UUID EVENTO = UUID.randomUUID();
  static final UUID SETOR = UUID.randomUUID();
  static final UUID ASSENTO = UUID.randomUUID();

  HttpServer server;
  HttpInventario inventario;
  final AtomicReference<String> authorization = new AtomicReference<>();
  int status = 200;
  String body = "";

  @BeforeEach
  void start() throws IOException {
    server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
          if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
          }
          exchange.close();
        });
    server.start();
    inventario = new HttpInventario("http://localhost:" + server.getAddress().getPort());
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @Test
  void reservationIsReadWithTheCustomerToken() {
    body =
        """
        {"id":"%s","eventoId":"%s","estado":"ATIVA","criadaEm":"2026-12-01T12:00:00Z",
         "expiraEm":"2026-12-01T12:10:00Z","encerradaEm":null,"valorTotal":370.00,
         "itens":[{"setorId":"%s","loteId":"%s","assentoId":"%s","precoUnitario":250.00},
                  {"setorId":"%s","loteId":"%s","assentoId":null,"precoUnitario":120.00}]}
        """
            .formatted(
                RESERVA, EVENTO, SETOR, UUID.randomUUID(), ASSENTO, SETOR, UUID.randomUUID());

    Inventario.ReservaInventario reserva = inventario.findReserva(RESERVA, "the-token");

    assertThat(authorization.get()).isEqualTo("Bearer the-token");
    assertThat(reserva.id()).isEqualTo(RESERVA);
    assertThat(reserva.eventoId()).isEqualTo(EVENTO);
    assertThat(reserva.estado()).isEqualTo("ATIVA");
    assertThat(reserva.expiraEm()).isEqualTo(Instant.parse("2026-12-01T12:10:00Z"));
    assertThat(reserva.itens()).hasSize(2);
    assertThat(reserva.itens().get(0).assentoId()).isEqualTo(ASSENTO);
    assertThat(reserva.itens().get(0).precoUnitario()).isEqualByComparingTo("250.00");
    assertThat(reserva.itens().get(1).assentoId()).isNull();
    assertThat(reserva.isOpen(Instant.parse("2026-12-01T12:09:59Z"))).isTrue();
    assertThat(reserva.isOpen(Instant.parse("2026-12-01T12:10:00Z"))).isFalse();
  }

  @Test
  void missingReservationIsNotFound() {
    status = 404;
    body = "{\"codigo\":\"RESERVA_NAO_ENCONTRADA\"}";

    assertThatThrownBy(() -> inventario.findReserva(RESERVA, "t"))
        .isInstanceOf(ReservaNaoEncontradaException.class);
  }

  @Test
  void reservationOfAnotherUserIsForbidden() {
    status = 403;
    body = "{\"codigo\":\"RESERVA_DE_OUTRO_USUARIO\"}";

    assertThatThrownBy(() -> inventario.findReserva(RESERVA, "t"))
        .isInstanceOf(ReservaDeOutroUsuarioException.class);
  }

  @Test
  void serverErrorAndRefusedTokenMeanUnavailable() {
    for (int code : new int[] {500, 503, 401}) {
      status = code;
      body = "{}";

      assertThatThrownBy(() -> inventario.findReserva(RESERVA, "t"))
          .as("status %d", code)
          .isInstanceOf(InventarioIndisponivelException.class);
      assertThatThrownBy(() -> inventario.findEvento(EVENTO))
          .as("status %d", code)
          .isInstanceOf(InventarioIndisponivelException.class);
    }
  }

  @Test
  void unreachableInventarioIsUnavailable() {
    server.stop(0);

    assertThatThrownBy(() -> inventario.findReserva(RESERVA, "t"))
        .isInstanceOf(InventarioIndisponivelException.class);
    assertThatThrownBy(() -> inventario.findEvento(EVENTO))
        .isInstanceOf(InventarioIndisponivelException.class);
  }

  @Test
  void eventComesFromTheCatalogWithTheSectorNames() {
    body =
        """
        {"evento":{"id":"%s","nome":"Festival de Verão","descricao":"x","categoria":"Música",
                   "dataHora":"2027-01-15T22:00:00Z","local":"Arena Porto Alegre",
                   "cidade":"Porto Alegre","imagemUrl":null,"aberturaVendasEm":null},
         "setores":[{"id":"%s","nome":"Pista","tipo":"PISTA","capacidade":100,
                     "assentosLivres":null,"loteVigente":null,"disponivel":true}]}
        """
            .formatted(EVENTO, SETOR);

    Optional<Inventario.EventoInventario> evento = inventario.findEvento(EVENTO);

    assertThat(authorization.get()).isNull();
    assertThat(evento)
        .hasValueSatisfying(
            found -> {
              assertThat(found.id()).isEqualTo(EVENTO);
              assertThat(found.nome()).isEqualTo("Festival de Verão");
              assertThat(found.dataHora()).isEqualTo(Instant.parse("2027-01-15T22:00:00Z"));
              assertThat(found.local()).isEqualTo("Arena Porto Alegre");
              assertThat(found.setores()).containsEntry(SETOR, "Pista");
            });
  }

  @Test
  void eventOutOfTheCatalogIsEmpty() {
    status = 404;

    assertThat(inventario.findEvento(EVENTO)).isEmpty();
  }

  @Test
  void emptyBodiesMeanUnavailable() {
    body = "{}";

    assertThatThrownBy(() -> inventario.findEvento(EVENTO))
        .isInstanceOf(InventarioIndisponivelException.class);
  }
}
