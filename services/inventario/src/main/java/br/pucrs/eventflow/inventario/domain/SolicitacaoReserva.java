package br.pucrs.eventflow.inventario.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What a customer asks to reserve: seats of numbered sectors and quantities of standing sectors,
 * all of one event.
 */
public record SolicitacaoReserva(
    UUID eventoId, List<UUID> assentoIds, List<QuantidadePista> pista) {

  /**
   * Most places, seats and standing places together, in one reservation. Keeps a single request
   * from holding a whole event for the reservation deadline and bounds the memory the allocation of
   * the places uses.
   */
  public static final int MAX_LUGARES = 10;

  /** Places asked in a standing sector. */
  public record QuantidadePista(UUID setorId, int quantidade) {}

  /**
   * Rejects a request without places, with a quantity below 1, with more than {@link #MAX_LUGARES}
   * places or with a repeated seat or sector.
   *
   * @throws InvalidReservationRequestException when the request is not valid
   */
  public SolicitacaoReserva {
    if (eventoId == null) {
      throw new InvalidReservationRequestException("eventoId is required");
    }
    assentoIds = assentoIds == null ? List.of() : assentoIds;
    pista = pista == null ? List.of() : pista;
    if (assentoIds.isEmpty() && pista.isEmpty()) {
      throw new InvalidReservationRequestException("at least one place is required");
    }
    // List.of(...).contains(null) throws, so the null check goes through a stream.
    if (assentoIds.stream().anyMatch(Objects::isNull)) {
      throw new InvalidReservationRequestException("seat id is required");
    }
    if (new HashSet<>(assentoIds).size() != assentoIds.size()) {
      throw new InvalidReservationRequestException("repeated seat");
    }
    Set<UUID> setores = new HashSet<>();
    // A long, so that quantities near Integer.MAX_VALUE do not overflow the sum.
    long lugares = assentoIds.size();
    for (QuantidadePista item : pista) {
      if (item == null || item.setorId() == null) {
        throw new InvalidReservationRequestException("setorId is required");
      }
      if (item.quantidade() < 1) {
        throw new InvalidReservationRequestException("quantidade must be at least 1");
      }
      if (!setores.add(item.setorId())) {
        throw new InvalidReservationRequestException("repeated sector");
      }
      lugares += item.quantidade();
    }
    if (lugares > MAX_LUGARES) {
      throw new InvalidReservationRequestException(
          "at most " + MAX_LUGARES + " places per reservation");
    }
    assentoIds = List.copyOf(assentoIds);
    pista = List.copyOf(pista);
  }

  /** The standing sectors asked for. */
  public Set<UUID> setoresPista() {
    Set<UUID> ids = new HashSet<>();
    pista.forEach(item -> ids.add(Objects.requireNonNull(item.setorId())));
    return ids;
  }
}
