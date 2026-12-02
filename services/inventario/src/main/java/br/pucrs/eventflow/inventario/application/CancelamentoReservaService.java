package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaEncerradaException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lets the customer give up an open reservation before paying (US-25). */
@Service
public class CancelamentoReservaService {

  /** Event type published when a reservation is cancelled. */
  public static final String RESERVATION_CANCELLED = "reservation.cancelled";

  private final ReservaRepository reservas;
  private final LiberacaoReserva liberacao;
  private final Clock clock;

  /** Creates the use case over the reservations, the release of places and the clock. */
  public CancelamentoReservaService(
      ReservaRepository reservas, LiberacaoReserva liberacao, Clock clock) {
    this.reservas = reservas;
    this.liberacao = liberacao;
    this.clock = clock;
  }

  /**
   * Cancels the reservation and gives its places back, all in one transaction. The reservation is
   * locked before its owner and state are checked, so a concurrent expiration and this cancellation
   * never both release it (design D2).
   *
   * @throws ReservaNaoEncontradaException when the reservation does not exist
   * @throws NotOwnerException when it belongs to another user
   * @throws ReservaEncerradaException when it is paid, closed or past its deadline
   */
  @Transactional
  public Reserva cancel(UUID reservaId, UUID userId) {
    Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    Reserva reserva =
        reservas
            .lockById(reservaId)
            .orElseThrow(() -> new ReservaNaoEncontradaException(reservaId));
    if (!reserva.isOwnedBy(userId)) {
      throw new NotOwnerException();
    }
    Reserva cancelada = reserva.cancel(now);
    liberacao.release(cancelada, RESERVATION_CANCELLED, now);
    return cancelada;
  }
}
