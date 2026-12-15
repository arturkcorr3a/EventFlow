package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** The atomic release of places shared by expiration and cancellation (US-24, design D2). */
class LiberacaoReservaTest {

  static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  static final UUID NUMERADO = UUID.randomUUID();
  static final UUID PISTA = UUID.randomUUID();
  static final UUID LOTE_NUMERADO = UUID.randomUUID();
  static final UUID LOTE_PISTA = UUID.randomUUID();

  private final AssentoRepository mapa = mock(AssentoRepository.class);
  private final EstoqueLoteRepository lotes = mock(EstoqueLoteRepository.class);
  private final ReservaRepository reservas = mock(ReservaRepository.class);
  private final OutboxRepository outbox = mock(OutboxRepository.class);
  private final CatalogoInvalidador catalogo = mock(CatalogoInvalidador.class);
  private final LiberacaoReserva liberacao =
      new LiberacaoReserva(mapa, lotes, reservas, outbox, catalogo);

  @Test
  void givesSeatsAndPlacesBackThenClosesAndWritesTheEvent() {
    UUID a = UUID.fromString("00000000-0000-4000-8000-000000000002");
    UUID b = UUID.fromString("00000000-0000-4000-8000-000000000001");
    Reserva expirada =
        reserva(seat(a), seat(b), standing(), standing()).expire(NOW.plusSeconds(600));

    liberacao.release(expirada, "reservation.expired", NOW);

    InOrder order = inOrder(mapa, lotes, reservas, outbox);
    order.verify(mapa).lockAssentos(List.of(b, a));
    order.verify(mapa).changeAssentos(List.of(b, a), EstadoAssento.RESERVADO, EstadoAssento.LIVRE);
    order.verify(lotes).lockBySetores(Set.of(NUMERADO, PISTA));
    order.verify(reservas).close(expirada);
    ArgumentCaptor<NovaMensagem> message = ArgumentCaptor.forClass(NovaMensagem.class);
    order.verify(outbox).registrar(message.capture(), eq(NOW));
    assertThat(message.getValue().agregadoTipo()).isEqualTo("RESERVA");
    assertThat(message.getValue().agregadoId()).isEqualTo(expirada.id());
    assertThat(message.getValue().tipoEvento()).isEqualTo("reservation.expired");
    assertThat(message.getValue().payload().get("estado")).isEqualTo("EXPIRADA");
    verify(catalogo).invalidar();
    verify(lotes).giveBack(LOTE_NUMERADO, 2);
    verify(lotes).giveBack(LOTE_PISTA, 2);
  }

  @Test
  void standingOnlyReservationLocksNoSeat() {
    Reserva expirada = reserva(standing()).expire(NOW.plusSeconds(600));

    liberacao.release(expirada, "reservation.expired", NOW);

    verify(mapa, never()).lockAssentos(any());
    verify(mapa, never()).changeAssentos(any(), any(), any());
    verify(lotes).giveBack(LOTE_PISTA, 1);
  }

  @Test
  void activeReservationIsNotReleased() {
    assertThatThrownBy(() -> liberacao.release(reserva(standing()), "reservation.expired", NOW))
        .isInstanceOf(IllegalArgumentException.class);
    verify(reservas, never()).close(any());
  }

  private static Reserva reserva(ReservaItem... itens) {
    return Reserva.create(UUID.randomUUID(), UUID.randomUUID(), List.of(itens), NOW);
  }

  private static ReservaItem seat(UUID assentoId) {
    return new ReservaItem(
        UUID.randomUUID(), NUMERADO, LOTE_NUMERADO, assentoId, new BigDecimal("250.00"));
  }

  private static ReservaItem standing() {
    return new ReservaItem(UUID.randomUUID(), PISTA, LOTE_PISTA, null, new BigDecimal("90.00"));
  }
}
