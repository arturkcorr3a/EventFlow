package br.pucrs.eventflow.checkout.inventario;

import br.pucrs.eventflow.checkout.application.Inventario;
import br.pucrs.eventflow.checkout.application.InventarioIndisponivelException;
import br.pucrs.eventflow.checkout.application.ReservaDeOutroUsuarioException;
import br.pucrs.eventflow.checkout.application.ReservaNaoEncontradaException;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The Inventário over its REST API, at the internal address {@code eventflow.inventario.url}
 * (design D8 and D9). The reservation is read with the customer's own token, so the Inventário
 * applies its owner rule; the event comes from the public catalog.
 */
@Component
class HttpInventario implements Inventario {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

  private final RestClient http;

  HttpInventario(@Value("${eventflow.inventario.url}") String baseUrl) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    requests.setReadTimeout(READ_TIMEOUT);
    this.http = RestClient.builder().requestFactory(requests).baseUrl(baseUrl).build();
  }

  @Override
  public ReservaInventario findReserva(UUID reservaId, String accessToken) {
    try {
      ReservaJson reserva =
          http.get()
              .uri("/api/inventario/reservas/{id}", reservaId)
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
              .retrieve()
              .body(ReservaJson.class);
      if (reserva == null) {
        throw new InventarioIndisponivelException("empty reservation " + reservaId);
      }
      return reserva.toReserva();
    } catch (RestClientResponseException e) {
      if (e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
        throw new ReservaNaoEncontradaException(reservaId.toString());
      }
      if (e.getStatusCode().isSameCodeAs(HttpStatus.FORBIDDEN)) {
        throw new ReservaDeOutroUsuarioException(reservaId.toString());
      }
      throw unavailable("reservation " + reservaId, e);
    } catch (RestClientException e) {
      throw unavailable("reservation " + reservaId, e);
    }
  }

  @Override
  public Optional<EventoInventario> findEvento(UUID eventoId) {
    return call(
        "event " + eventoId,
        () -> {
          try {
            DetalheJson detalhe =
                http.get()
                    .uri("/api/inventario/catalogo/eventos/{id}", eventoId)
                    .retrieve()
                    .body(DetalheJson.class);
            if (detalhe == null || detalhe.evento() == null) {
              throw unavailable("event " + eventoId + ": empty body", null);
            }
            return Optional.of(detalhe.toEvento());
          } catch (RestClientResponseException e) {
            if (e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
              return Optional.empty();
            }
            throw e;
          }
        });
  }

  /** Any other refusal or failure of the Inventário means the order cannot be created now. */
  private static <T> T call(String what, Supplier<T> request) {
    try {
      return request.get();
    } catch (RestClientException e) {
      throw unavailable(what, e);
    }
  }

  private static InventarioIndisponivelException unavailable(String what, Exception cause) {
    return new InventarioIndisponivelException("could not read the " + what, cause);
  }

  /** Body of {@code GET /api/inventario/reservas/{id}}; only the fields the order needs. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record ReservaJson(
      UUID id, UUID eventoId, String estado, Instant expiraEm, List<ItemJson> itens) {

    ReservaInventario toReserva() {
      List<ItemReserva> places =
          itens == null
              ? List.of()
              : itens.stream()
                  .map(
                      item ->
                          new ItemReserva(item.setorId(), item.assentoId(), item.precoUnitario()))
                  .toList();
      return new ReservaInventario(id, eventoId, estado, expiraEm, places);
    }
  }

  /** One place of the reservation. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record ItemJson(UUID setorId, UUID assentoId, BigDecimal precoUnitario) {}

  /** Body of {@code GET /api/inventario/catalogo/eventos/{id}}. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record DetalheJson(EventoJson evento, List<SetorJson> setores) {

    EventoInventario toEvento() {
      Map<UUID, String> nomes = new LinkedHashMap<>();
      if (setores != null) {
        setores.forEach(setor -> nomes.put(setor.id(), setor.nome()));
      }
      return new EventoInventario(
          evento.id(), evento.nome(), evento.dataHora(), evento.local(), Map.copyOf(nomes));
    }
  }

  /** The event in the catalog. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record EventoJson(UUID id, String nome, Instant dataHora, String local) {}

  /** A sector in the catalog. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record SetorJson(UUID id, String nome) {}
}
