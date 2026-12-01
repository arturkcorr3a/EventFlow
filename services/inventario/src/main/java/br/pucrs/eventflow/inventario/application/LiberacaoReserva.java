package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.EstadoReserva;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Gives the places of a closed reservation back to the inventory (US-24, design D2): seats back to
 * LIVRE, places back to their batches, the final state stored and the event written to the outbox.
 * Runs in the transaction of the caller, which must already hold the lock of the reservation, so
 * that all of it is atomic. Expiration (US-24) and cancellation (US-25) share it.
 */
@Component
public class LiberacaoReserva {

  private final AssentoRepository mapa;
  private final EstoqueLoteRepository lotes;
  private final ReservaRepository reservas;
  private final OutboxRepository outbox;
  private final CatalogoInvalidador catalogo;

  /** Creates the component over the inventory storage, the outbox and the catalog cache. */
  public LiberacaoReserva(
      AssentoRepository mapa,
      EstoqueLoteRepository lotes,
      ReservaRepository reservas,
      OutboxRepository outbox,
      CatalogoInvalidador catalogo) {
    this.mapa = mapa;
    this.lotes = lotes;
    this.reservas = reservas;
    this.outbox = outbox;
    this.catalogo = catalogo;
  }

  /**
   * Releases the places of the reservation, already moved to a final state by the domain, and
   * writes {@code tipoEvento} to the outbox. Locks follow the order reservation, seats by id,
   * batches by id (US-23, design D2).
   */
  public void release(Reserva closed, String tipoEvento, Instant now) {
    if (closed.estado() != EstadoReserva.EXPIRADA && closed.estado() != EstadoReserva.CANCELADA) {
      throw new IllegalArgumentException("only an expired or cancelled reservation is released");
    }
    List<UUID> assentoIds =
        List.copyOf(
            closed.itens().stream()
                .map(ReservaItem::assentoId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new)));
    if (!assentoIds.isEmpty()) {
      mapa.lockAssentos(assentoIds);
      mapa.changeAssentos(assentoIds, EstadoAssento.RESERVADO, EstadoAssento.LIVRE);
    }

    lotes.lockBySetores(
        closed.itens().stream().map(ReservaItem::setorId).collect(Collectors.toSet()));
    closed.itens().stream()
        .collect(Collectors.groupingBy(ReservaItem::loteId, TreeMap::new, Collectors.counting()))
        .forEach((loteId, count) -> lotes.giveBack(loteId, count.intValue()));

    reservas.close(closed);
    outbox.registrar(ReservaEventPayload.message(closed, tipoEvento), now);
    // The places are back on sale: the catalog (US-21) shows them after the commit.
    catalogo.invalidar();
  }
}
