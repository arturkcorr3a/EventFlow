package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.AlocacaoLotes;
import br.pucrs.eventflow.inventario.domain.Assento;
import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.Evento;
import br.pucrs.eventflow.inventario.domain.Lote;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import br.pucrs.eventflow.inventario.domain.Setor;
import br.pucrs.eventflow.inventario.domain.SolicitacaoReserva;
import br.pucrs.eventflow.inventario.domain.TipoSetor;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Creates and reads temporary reservations of places (US-23). */
@Service
public class ReservaService {

  /** Event type published when a reservation is created. */
  public static final String RESERVATION_CREATED = "reservation.created";

  private final AssentoRepository mapa;
  private final EstoqueLoteRepository lotes;
  private final ReservaRepository reservas;
  private final EventoRepository eventos;
  private final OutboxRepository outbox;
  private final CatalogoInvalidador catalogo;
  private final Clock clock;

  /**
   * Creates the use case over the events, the inventory storage, the outbox, the catalog and the
   * clock.
   */
  public ReservaService(
      EventoRepository eventos,
      AssentoRepository mapa,
      EstoqueLoteRepository lotes,
      ReservaRepository reservas,
      OutboxRepository outbox,
      CatalogoInvalidador catalogo,
      Clock clock) {
    this.eventos = eventos;
    this.mapa = mapa;
    this.lotes = lotes;
    this.reservas = reservas;
    this.outbox = outbox;
    this.catalogo = catalogo;
    this.clock = clock;
  }

  /**
   * Reserves every place asked for, or none (US-23, design D1 to D4). Seats are locked before the
   * batches, both in ascending order of id, so that concurrent reservations never deadlock.
   *
   * @throws EventoNaoEncontradoException when the event does not exist
   * @throws ReservationRejectedException when the event is not on sale or a seat or sector is not
   *     of the event
   * @throws ReservationConflictException when a seat is not free or a sector has not enough places
   *     on sale; nothing is written
   */
  @Transactional
  public Reserva reserve(UUID clienteId, SolicitacaoReserva solicitacao) {
    Instant now = now();
    Evento evento =
        eventos.buscar(solicitacao.eventoId()).orElseThrow(EventoNaoEncontradoException::new);
    if (!isOnSale(evento, now)) {
      throw new ReservationRejectedException("the event is not on sale");
    }
    requireStandingSectorsOf(evento, solicitacao);

    List<Assento> assentos = seatsOf(evento, solicitacao);
    List<UUID> assentosEmConflito = takenSeats(assentos);

    Map<UUID, Integer> placesPerSector = placesPerSector(assentos, solicitacao);
    Map<UUID, List<Lote>> lotesPerSector =
        lotes.lockBySetores(placesPerSector.keySet()).stream()
            .collect(Collectors.groupingBy(Lote::setorId));
    Map<UUID, List<Lote>> allocation = new LinkedHashMap<>();
    List<UUID> setoresSemDisponibilidade = new ArrayList<>();
    placesPerSector.forEach(
        (setorId, quantidade) ->
            AlocacaoLotes.allocate(lotesPerSector.getOrDefault(setorId, List.of()), quantidade, now)
                .ifPresentOrElse(
                    places -> allocation.put(setorId, places),
                    () -> setoresSemDisponibilidade.add(setorId)));

    if (!assentosEmConflito.isEmpty() || !setoresSemDisponibilidade.isEmpty()) {
      throw new ReservationConflictException(assentosEmConflito, setoresSemDisponibilidade);
    }

    List<ReservaItem> itens = items(assentos, solicitacao, allocation);
    mapa.changeAssentos(
        assentos.stream().map(Assento::id).toList(), EstadoAssento.LIVRE, EstadoAssento.RESERVADO);
    itens.stream()
        .collect(Collectors.groupingBy(ReservaItem::loteId, TreeMap::new, Collectors.counting()))
        .forEach((loteId, count) -> lotes.take(loteId, count.intValue()));

    Reserva reserva = Reserva.create(evento.id(), clienteId, itens, now);
    reservas.insert(reserva);
    // Same transaction as the reservation: the outbox of US-18 relays it to Kafka (design D6).
    outbox.registrar(ReservaEventPayload.message(reserva, RESERVATION_CREATED), now);
    // The availability shown by the catalog (US-21) changed; the invalidation runs after commit.
    catalogo.invalidar();
    return reserva;
  }

  /**
   * The reservation, for its owner.
   *
   * @throws ReservaNaoEncontradaException when it does not exist
   * @throws NotOwnerException when it belongs to another user
   */
  @Transactional(readOnly = true)
  public Reserva find(UUID reservaId, UUID userId) {
    Reserva reserva =
        reservas
            .findById(reservaId)
            .orElseThrow(() -> new ReservaNaoEncontradaException(reservaId));
    if (!reserva.isOwnedBy(userId)) {
      throw new NotOwnerException();
    }
    return reserva;
  }

  /** Published and with sales already open (US-23, design D4). */
  private static boolean isOnSale(Evento evento, Instant now) {
    return evento.estado() == EstadoEvento.PUBLICADO
        && !now.isBefore(evento.dados().aberturaVendasEm());
  }

  private void requireStandingSectorsOf(Evento evento, SolicitacaoReserva solicitacao) {
    Map<UUID, Setor> setores =
        mapa.findSetores(solicitacao.setoresPista()).stream()
            .collect(Collectors.toMap(Setor::id, Function.identity()));
    for (SolicitacaoReserva.QuantidadePista item : solicitacao.pista()) {
      Setor setor = setores.get(item.setorId());
      if (setor == null
          || !setor.eventoId().equals(evento.id())
          || setor.tipo() != TipoSetor.PISTA) {
        throw new ReservationRejectedException(
            "sector " + item.setorId() + " is not a standing sector of the event");
      }
    }
  }

  /** The seats asked for, in ascending order of id, all of them of the event. */
  private List<Assento> seatsOf(Evento evento, SolicitacaoReserva solicitacao) {
    if (solicitacao.assentoIds().isEmpty()) {
      return List.of();
    }
    List<Assento> assentos = mapa.findAssentos(solicitacao.assentoIds());
    boolean allOfTheEvent =
        assentos.size() == solicitacao.assentoIds().size()
            && assentos.stream().allMatch(assento -> assento.eventoId().equals(evento.id()));
    if (!allOfTheEvent) {
      throw new ReservationRejectedException("a seat does not belong to the event");
    }
    return assentos.stream().sorted(Comparator.comparing(Assento::id)).toList();
  }

  /**
   * Locks the free seats and returns the ones that could not be taken: not free, or locked right
   * now by a concurrent reservation (US-23, design D1). Those fail at once instead of holding a
   * connection while they wait.
   */
  private List<UUID> takenSeats(List<Assento> assentos) {
    if (assentos.isEmpty()) {
      return List.of();
    }
    Set<UUID> lockedFree =
        mapa.tryLockAssentos(assentos.stream().map(Assento::id).toList()).stream()
            .filter(Assento::isFree)
            .map(Assento::id)
            .collect(Collectors.toSet());
    return assentos.stream().map(Assento::id).filter(id -> !lockedFree.contains(id)).toList();
  }

  /** Places asked for in each sector, in ascending order of sector id. */
  private static Map<UUID, Integer> placesPerSector(
      List<Assento> assentos, SolicitacaoReserva solicitacao) {
    Map<UUID, Integer> places = new TreeMap<>();
    assentos.forEach(assento -> places.merge(assento.setorId(), 1, Integer::sum));
    solicitacao
        .pista()
        .forEach(item -> places.merge(item.setorId(), item.quantidade(), Integer::sum));
    return places;
  }

  /** One item per seat and per standing place, each with the batch picked for it. */
  private static List<ReservaItem> items(
      List<Assento> assentos, SolicitacaoReserva solicitacao, Map<UUID, List<Lote>> allocation) {
    Map<UUID, Iterator<Lote>> next = new TreeMap<>();
    allocation.forEach((setorId, places) -> next.put(setorId, places.iterator()));
    List<ReservaItem> itens = new ArrayList<>();
    for (Assento assento : assentos) {
      itens.add(ReservaItem.of(next.get(assento.setorId()).next(), assento.id()));
    }
    for (SolicitacaoReserva.QuantidadePista item : solicitacao.pista()) {
      for (int i = 0; i < item.quantidade(); i++) {
        itens.add(ReservaItem.of(next.get(item.setorId()).next(), null));
      }
    }
    return itens;
  }

  /** Truncated to the precision of PostgreSQL timestamps, so that stored values compare equal. */
  private Instant now() {
    return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
  }
}
