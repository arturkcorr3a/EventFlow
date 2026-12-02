package br.pucrs.eventflow.checkout.workers;

import br.pucrs.eventflow.checkout.application.IdempotencyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Periodically deletes the expired idempotency keys (US-28, design D9); a failure is retried. */
@Component
class IdempotencyKeyCleanup {

  private static final Logger LOG = LoggerFactory.getLogger(IdempotencyKeyCleanup.class);

  private final IdempotencyService service;

  IdempotencyKeyCleanup(IdempotencyService service) {
    this.service = service;
  }

  @Scheduled(
      initialDelayString = "${eventflow.idempotencia.cleanup-interval-ms:3600000}",
      fixedDelayString = "${eventflow.idempotencia.cleanup-interval-ms:3600000}")
  void purge() {
    try {
      int removed = service.purgeExpired();
      if (removed > 0) {
        LOG.info("Removed {} expired idempotency keys", removed);
      }
    } catch (RuntimeException e) {
      LOG.warn("Cleanup of idempotency keys failed, will retry: {}", e.toString());
    }
  }
}
