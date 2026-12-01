package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Reserva;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Expires the active reservations past their deadline (US-24). The deadline is read from the
 * database on every run, so a restart of the service loses no expiration (design D1).
 */
@Service
public class ExpiracaoReservaService {

  /** Event type published when a reservation expires. */
  public static final String RESERVATION_EXPIRED = "reservation.expired";

  /** Reservations expired per transaction (design D4). */
  static final int BATCH_SIZE = 50;

  private final ReservaRepository reservas;
  private final LiberacaoReserva liberacao;
  private final Clock clock;

  /** Creates the use case over the reservations, the release of places and the clock. */
  public ExpiracaoReservaService(
      ReservaRepository reservas, LiberacaoReserva liberacao, Clock clock) {
    this.reservas = reservas;
    this.liberacao = liberacao;
    this.clock = clock;
  }

  /**
   * Expires one batch of overdue reservations in a single transaction: each one moves to EXPIRADA,
   * gives its places back and writes {@code reservation.expired} to the outbox.
   *
   * @return how many reservations were expired
   */
  @Transactional
  public int expireDue() {
    Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    List<UUID> due = reservas.lockExpired(now, BATCH_SIZE);
    for (UUID reservaId : due) {
      Reserva reserva =
          reservas
              .findById(reservaId)
              .orElseThrow(() -> new IllegalStateException("locked reservation vanished"));
      liberacao.release(reserva.expire(now), RESERVATION_EXPIRED, now);
    }
    return due.size();
  }
}
