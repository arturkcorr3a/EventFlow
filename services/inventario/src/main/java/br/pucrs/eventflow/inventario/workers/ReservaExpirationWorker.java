package br.pucrs.eventflow.inventario.workers;

import br.pucrs.eventflow.inventario.application.ExpiracaoReservaService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the expiration of overdue reservations periodically (US-24, design D1). */
@Component
class ReservaExpirationWorker {

  private static final Logger log = LoggerFactory.getLogger(ReservaExpirationWorker.class);

  private final ExpiracaoReservaService expiracao;

  ReservaExpirationWorker(ExpiracaoReservaService expiracao) {
    this.expiracao = expiracao;
  }

  /** Expires batches until no overdue reservation is left. */
  @Scheduled(fixedDelayString = "${inventario.reserva.expiration-interval}")
  void expireDue() {
    try {
      int expired;
      do {
        expired = expiracao.expireDue();
        if (expired > 0) {
          log.info("Expired {} reservations", expired);
        }
      } while (expired > 0);
    } catch (RuntimeException e) {
      // Database unavailable, for instance: the deadlines are in the database, so the next run
      // picks the overdue reservations up.
      log.warn("Reservation expiration run failed", e);
    }
  }
}
