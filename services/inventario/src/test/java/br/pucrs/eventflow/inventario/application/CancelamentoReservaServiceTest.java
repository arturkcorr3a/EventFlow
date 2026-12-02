package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.inventario.domain.EstadoReserva;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaEncerradaException;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The cancellation use case (US-25) with the storage mocked. */
class CancelamentoReservaServiceTest {

  static final Instant CRIADA = Instant.parse("2026-12-01T12:00:00Z");
  static final Instant NOW = CRIADA.plusSeconds(120);
  static final UUID CLIENTE = UUID.randomUUID();

  private final ReservaRepository reservas = mock(ReservaRepository.class);
  private final LiberacaoReserva liberacao = mock(LiberacaoReserva.class);
  private final CancelamentoReservaService service =
      new CancelamentoReservaService(reservas, liberacao, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void ownerCancelsAndThePlacesAreReleased() {
    Reserva reserva = reserva();
    when(reservas.lockById(reserva.id())).thenReturn(Optional.of(reserva));

    Reserva cancelada = service.cancel(reserva.id(), CLIENTE);

    assertThat(cancelada.estado()).isEqualTo(EstadoReserva.CANCELADA);
    assertThat(cancelada.encerradaEm()).isEqualTo(NOW);
    verify(liberacao).release(cancelada, "reservation.cancelled", NOW);
  }

  @Test
  void anotherUserCannotCancel() {
    Reserva reserva = reserva();
    when(reservas.lockById(reserva.id())).thenReturn(Optional.of(reserva));

    assertThatThrownBy(() -> service.cancel(reserva.id(), UUID.randomUUID()))
        .isInstanceOf(NotOwnerException.class);
    verify(liberacao, never()).release(any(), any(), any());
  }

  @Test
  void paidReservationCannotBeCancelled() {
    Reserva paga = reserva().confirm(CRIADA);
    when(reservas.lockById(paga.id())).thenReturn(Optional.of(paga));

    assertThatThrownBy(() -> service.cancel(paga.id(), CLIENTE))
        .isInstanceOf(ReservaEncerradaException.class);
    verify(liberacao, never()).release(any(), eq("reservation.cancelled"), any());
  }

  @Test
  void missingReservationIsNotFound() {
    when(reservas.lockById(any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.cancel(UUID.randomUUID(), CLIENTE))
        .isInstanceOf(ReservaNaoEncontradaException.class);
  }

  private static Reserva reserva() {
    return Reserva.create(
        UUID.randomUUID(),
        CLIENTE,
        List.of(
            new ReservaItem(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, BigDecimal.TEN)),
        CRIADA);
  }
}
