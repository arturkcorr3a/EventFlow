package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.inventario.domain.EstadoReserva;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The scan for overdue reservations (US-24, design D1 and D4) with the storage mocked. */
class ExpiracaoReservaServiceTest {

  static final Instant CRIADA = Instant.parse("2026-12-01T12:00:00Z");
  static final Instant NOW = CRIADA.plus(Duration.ofMinutes(10));

  private final ReservaRepository reservas = mock(ReservaRepository.class);
  private final LiberacaoReserva liberacao = mock(LiberacaoReserva.class);
  private final ExpiracaoReservaService service =
      new ExpiracaoReservaService(reservas, liberacao, Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void expiresEveryOverdueReservationFound() {
    Reserva first = reserva();
    Reserva second = reserva();
    when(reservas.lockExpired(NOW, ExpiracaoReservaService.BATCH_SIZE))
        .thenReturn(List.of(first.id(), second.id()));
    when(reservas.findById(first.id())).thenReturn(Optional.of(first));
    when(reservas.findById(second.id())).thenReturn(Optional.of(second));

    assertThat(service.expireDue()).isEqualTo(2);

    ArgumentCaptor<Reserva> released = ArgumentCaptor.forClass(Reserva.class);
    verify(liberacao, times(2)).release(released.capture(), eq("reservation.expired"), eq(NOW));
    assertThat(released.getAllValues())
        .allSatisfy(
            reserva -> {
              assertThat(reserva.estado()).isEqualTo(EstadoReserva.EXPIRADA);
              assertThat(reserva.encerradaEm()).isEqualTo(NOW);
            });
  }

  @Test
  void nothingOverdueReleasesNothing() {
    when(reservas.lockExpired(any(), any(Integer.class))).thenReturn(List.of());

    assertThat(service.expireDue()).isZero();

    verify(liberacao, never()).release(any(), any(), any());
  }

  private static Reserva reserva() {
    return Reserva.create(
        UUID.randomUUID(),
        UUID.randomUUID(),
        List.of(
            new ReservaItem(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, BigDecimal.TEN)),
        CRIADA);
  }
}
