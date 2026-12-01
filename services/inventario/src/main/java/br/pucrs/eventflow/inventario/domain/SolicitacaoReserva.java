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

  /** Places asked in a standing sector. */
  public record QuantidadePista(UUID setorId, int quantidade) {}

  /**
   * Rejects a request without places, with a quantity below 1 or with a repeated seat or sector.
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
