package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.inventario.domain.Assento;
import br.pucrs.eventflow.inventario.domain.DadosEvento;
import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.EstadoReserva;
import br.pucrs.eventflow.inventario.domain.Evento;
import br.pucrs.eventflow.inventario.domain.Lote;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import br.pucrs.eventflow.inventario.domain.Setor;
import br.pucrs.eventflow.inventario.domain.SolicitacaoReserva;
import br.pucrs.eventflow.inventario.domain.SolicitacaoReserva.QuantidadePista;
import br.pucrs.eventflow.inventario.domain.TipoSetor;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** Orchestration of the reservation use case, with the storage mocked. */
class ReservaServiceTest {

  static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  static final UUID EVENTO = UUID.randomUUID();
  static final UUID CLIENTE = UUID.randomUUID();
  static final UUID NUMERADO = UUID.randomUUID();
  static final UUID PISTA = UUID.randomUUID();

  private final AssentoRepository mapa = mock(AssentoRepository.class);
  private final EstoqueLoteRepository lotes = mock(EstoqueLoteRepository.class);
  private final ReservaRepository reservas = mock(ReservaRepository.class);
  private final EventoRepository eventos = mock(EventoRepository.class);
  private final OutboxRepository outbox = mock(OutboxRepository.class);
  private final CatalogoInvalidador catalogo = mock(CatalogoInvalidador.class);
  private final ReservaService service =
      new ReservaService(
          eventos, mapa, lotes, reservas, outbox, catalogo, Clock.fixed(NOW, ZoneOffset.UTC));

  private final Lote loteNumerado = lote(NUMERADO, "200.00", 10);
  private final Lote lotePista = lote(PISTA, "90.00", 5);

  @BeforeEach
  void publishedEvent() {
    when(eventos.buscar(EVENTO))
        .thenReturn(Optional.of(evento(EstadoEvento.PUBLICADO, NOW.minusSeconds(60))));
    when(mapa.findSetores(any())).thenReturn(List.of(new Setor(PISTA, EVENTO, TipoSetor.PISTA)));
    when(lotes.lockBySetores(any())).thenReturn(List.of(loteNumerado, lotePista));
  }

  @Test
  void reservesSeatsAndStandingPlacesInOneGo() {
    Assento assento = assento(EstadoAssento.LIVRE);
    seats(List.of(assento));

    Reserva reserva =
        service.reserve(
            CLIENTE,
            new SolicitacaoReserva(
                EVENTO, List.of(assento.id()), List.of(new QuantidadePista(PISTA, 2))));

    assertThat(reserva.estado()).isEqualTo(EstadoReserva.ATIVA);
    assertThat(reserva.clienteId()).isEqualTo(CLIENTE);
    assertThat(reserva.expiraEm()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
    assertThat(reserva.itens())
        .extracting(ReservaItem::assentoId)
        .containsExactly(assento.id(), null, null);
    assertThat(reserva.valorTotal()).isEqualByComparingTo("380.00");

    InOrder order = inOrder(mapa, lotes, reservas, outbox);
    order.verify(mapa).tryLockAssentos(List.of(assento.id()));
    order.verify(lotes).lockBySetores(any());
    order
        .verify(mapa)
        .changeAssentos(List.of(assento.id()), EstadoAssento.LIVRE, EstadoAssento.RESERVADO);
    order.verify(reservas).insert(reserva);
    order.verify(outbox).registrar(any(NovaMensagem.class), eq(NOW));
    verify(lotes).take(loteNumerado.id(), 1);
    verify(lotes).take(lotePista.id(), 2);
    verify(catalogo).invalidar();
  }

  @Test
  void seatNotFreeIsConflictAndNothingIsWritten() {
    Assento livre = assento(EstadoAssento.LIVRE);
    Assento ocupado = assento(EstadoAssento.RESERVADO);
    seats(List.of(livre, ocupado));

    assertThatThrownBy(
            () ->
                service.reserve(
                    CLIENTE,
                    new SolicitacaoReserva(EVENTO, List.of(livre.id(), ocupado.id()), List.of())))
        .isInstanceOfSatisfying(
            ReservationConflictException.class,
            e -> {
              assertThat(e.assentosEmConflito()).containsExactly(ocupado.id());
              assertThat(e.setoresSemDisponibilidade()).isEmpty();
            });
    verifyNothingWritten();
  }

  @Test
  void standingSectorWithoutEnoughPlacesIsConflict() {
    assertThatThrownBy(
            () ->
                service.reserve(
                    CLIENTE,
                    new SolicitacaoReserva(
                        EVENTO, List.of(), List.of(new QuantidadePista(PISTA, 6)))))
        .isInstanceOfSatisfying(
            ReservationConflictException.class,
            e -> assertThat(e.setoresSemDisponibilidade()).containsExactly(PISTA));
    verifyNothingWritten();
  }

  @Test
  void missingEventIsNotFound() {
    UUID outro = UUID.randomUUID();
    when(eventos.buscar(outro)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.reserve(CLIENTE, standing(outro)))
        .isInstanceOf(EventoNaoEncontradoException.class);
    verifyNothingWritten();
  }

  @Test
  void eventNotOnSaleIsRejected() {
    when(eventos.buscar(EVENTO))
        .thenReturn(Optional.of(evento(EstadoEvento.RASCUNHO, NOW.minusSeconds(60))));

    assertThatThrownBy(() -> service.reserve(CLIENTE, standing(EVENTO)))
        .isInstanceOf(ReservationRejectedException.class);
    verifyNothingWritten();
  }

  @Test
  void salesNotOpenYetAreRejected() {
    when(eventos.buscar(EVENTO))
        .thenReturn(Optional.of(evento(EstadoEvento.PUBLICADO, NOW.plusSeconds(1))));

    assertThatThrownBy(() -> service.reserve(CLIENTE, standing(EVENTO)))
        .isInstanceOf(ReservationRejectedException.class);
    verifyNothingWritten();
  }

  @Test
  void salesOpenAtTheOpeningInstant() {
    when(eventos.buscar(EVENTO)).thenReturn(Optional.of(evento(EstadoEvento.PUBLICADO, NOW)));
    seats(List.of());

    assertThat(service.reserve(CLIENTE, standing(EVENTO)).estado()).isEqualTo(EstadoReserva.ATIVA);
  }

  @Test
  void seatOfAnotherEventIsRejected() {
    Assento outro =
        new Assento(UUID.randomUUID(), NUMERADO, UUID.randomUUID(), EstadoAssento.LIVRE);
    seats(List.of(outro));

    assertThatThrownBy(
            () ->
                service.reserve(
                    CLIENTE, new SolicitacaoReserva(EVENTO, List.of(outro.id()), List.of())))
        .isInstanceOf(ReservationRejectedException.class);
    verifyNothingWritten();
  }

  @Test
  void unknownSeatIsRejected() {
    seats(List.of());

    assertThatThrownBy(
            () ->
                service.reserve(
                    CLIENTE, new SolicitacaoReserva(EVENTO, List.of(UUID.randomUUID()), List.of())))
        .isInstanceOf(ReservationRejectedException.class);
  }

  @Test
  void numberedSectorAskedAsStandingIsRejected() {
    when(mapa.findSetores(any())).thenReturn(List.of(new Setor(PISTA, EVENTO, TipoSetor.NUMERADO)));

    assertThatThrownBy(() -> service.reserve(CLIENTE, standing(EVENTO)))
        .isInstanceOf(ReservationRejectedException.class);
  }

  @Test
  void ownerReadsTheReservation() {
    Reserva reserva = reservaOf(CLIENTE);
    when(reservas.findById(reserva.id())).thenReturn(Optional.of(reserva));

    assertThat(service.find(reserva.id(), CLIENTE)).isEqualTo(reserva);
  }

  @Test
  void anotherUserCannotReadTheReservation() {
    Reserva reserva = reservaOf(CLIENTE);
    when(reservas.findById(reserva.id())).thenReturn(Optional.of(reserva));

    assertThatThrownBy(() -> service.find(reserva.id(), UUID.randomUUID()))
        .isInstanceOf(NotOwnerException.class);
  }

  @Test
  void missingReservationIsNotFound() {
    when(reservas.findById(any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.find(UUID.randomUUID(), CLIENTE))
        .isInstanceOf(ReservaNaoEncontradaException.class);
  }

  @Test
  void payloadCarriesTheDeadlineAndTheItems() {
    seats(List.of());
    Reserva reserva = service.reserve(CLIENTE, standing(EVENTO));

    ArgumentCaptor<NovaMensagem> message = ArgumentCaptor.forClass(NovaMensagem.class);
    verify(outbox).registrar(message.capture(), eq(NOW));
    assertThat(message.getValue().agregadoTipo()).isEqualTo("RESERVA");
    assertThat(message.getValue().agregadoId()).isEqualTo(reserva.id());
    assertThat(message.getValue().tipoEvento()).isEqualTo("reservation.created");
    Map<String, Object> payload = message.getValue().payload();
    assertThat(payload.get("reservaId")).isEqualTo(reserva.id().toString());
    assertThat(payload.get("estado")).isEqualTo("ATIVA");
    assertThat(payload.get("expiraEm")).isEqualTo(NOW.plus(Duration.ofMinutes(10)).toString());
    assertThat(payload.get("encerradaEm")).isNull();
    List<?> itens = (List<?>) payload.get("itens");
    assertThat(itens).hasSize(1);
    assertThat(((Map<?, ?>) itens.get(0)).get("loteId")).isEqualTo(lotePista.id().toString());
    assertThat(((Map<?, ?>) itens.get(0)).get("assentoId")).isNull();
  }

  @Test
  void seatLockedByConcurrentReservationIsConflictWithoutWaiting() {
    Assento disputado = assento(EstadoAssento.LIVRE);
    when(mapa.findAssentos(any())).thenReturn(List.of(disputado));
    // Held by another transaction: SKIP LOCKED leaves it out.
    when(mapa.tryLockAssentos(any())).thenReturn(List.of());

    assertThatThrownBy(
            () ->
                service.reserve(
                    CLIENTE, new SolicitacaoReserva(EVENTO, List.of(disputado.id()), List.of())))
        .isInstanceOfSatisfying(
            ReservationConflictException.class,
            e -> assertThat(e.assentosEmConflito()).containsExactly(disputado.id()));
    verifyNothingWritten();
  }

  /** The seats exist with these states and none is held by a concurrent transaction. */
  private void seats(List<Assento> assentos) {
    when(mapa.findAssentos(any())).thenReturn(assentos);
    when(mapa.tryLockAssentos(any())).thenReturn(assentos);
  }

  private void verifyNothingWritten() {
    verify(mapa, never()).changeAssentos(any(), any(), any());
    verify(lotes, never()).take(any(), anyInt());
    verify(reservas, never()).insert(any());
    verify(outbox, never()).registrar(any(), any());
    verify(catalogo, never()).invalidar();
  }

  private static SolicitacaoReserva standing(UUID eventoId) {
    return new SolicitacaoReserva(eventoId, List.of(), List.of(new QuantidadePista(PISTA, 1)));
  }

  private static Evento evento(EstadoEvento estado, Instant aberturaVendas) {
    DadosEvento dados =
        new DadosEvento(
            "Show",
            "Descrição",
            "Música",
            NOW.plus(Duration.ofDays(30)),
            "Arena",
            "Porto Alegre",
            aberturaVendas);
    return new Evento(
        EVENTO, UUID.randomUUID(), dados, null, estado, NOW.minus(Duration.ofDays(5)));
  }

  private static Assento assento(EstadoAssento estado) {
    return new Assento(UUID.randomUUID(), NUMERADO, EVENTO, estado);
  }

  private static Lote lote(UUID setorId, String preco, int disponivel) {
    return new Lote(
        UUID.randomUUID(),
        setorId,
        "Lote 1",
        1,
        new BigDecimal(preco),
        disponivel,
        disponivel,
        NOW.minus(Duration.ofDays(1)),
        NOW.plus(Duration.ofDays(1)));
  }

  private static Reserva reservaOf(UUID clienteId) {
    return Reserva.create(
        EVENTO,
        clienteId,
        List.of(
            new ReservaItem(
                UUID.randomUUID(), PISTA, UUID.randomUUID(), null, new BigDecimal("1.00"))),
        NOW);
  }
}
