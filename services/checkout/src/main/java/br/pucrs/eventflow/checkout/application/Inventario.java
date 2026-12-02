package br.pucrs.eventflow.checkout.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Reads of the Inventário that the creation of an order needs (outbound port, design D3). */
public interface Inventario {

  /**
   * The reservation, read on behalf of the customer with their own access token, so that the
   * Inventário applies its owner rule.
   *
   * @throws ReservaNaoEncontradaException when it does not exist
   * @throws ReservaDeOutroUsuarioException when it belongs to another user
   * @throws InventarioIndisponivelException when the Inventário cannot answer
   */
  ReservaInventario findReserva(UUID reservaId, String accessToken);

  /**
   * The event as the public catalog shows it; empty when it is not in the catalog.
   *
   * @throws InventarioIndisponivelException when the Inventário cannot answer
   */
  Optional<EventoInventario> findEvento(UUID eventoId);

  /** A reservation as the Inventário returns it. */
  record ReservaInventario(
      UUID id, UUID eventoId, String estado, Instant expiraEm, List<ItemReserva> itens) {

    /** Active in the Inventário and still within its deadline at {@code agora}. */
    public boolean isOpen(Instant agora) {
      return "ATIVA".equals(estado) && expiraEm != null && agora.isBefore(expiraEm);
    }
  }

  /** One place of a reservation; {@code assentoId} is null in a standing sector. */
  record ItemReserva(UUID setorId, UUID assentoId, BigDecimal precoUnitario) {}

  /** An event of the catalog, with the names of its sectors by id. */
  record EventoInventario(
      UUID id, String nome, Instant dataHora, String local, Map<UUID, String> setores) {}
}
