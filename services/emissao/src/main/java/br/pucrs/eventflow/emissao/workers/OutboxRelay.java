package br.pucrs.eventflow.emissao.workers;

import br.pucrs.eventflow.emissao.application.OutboxRelayService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically drains the outbox to Kafka; a failing cycle is logged and tried again (US-34, as in
 * the Inventário).
 */
@Component
@ConditionalOnProperty(name = "outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
class OutboxRelay {

  private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);

  private final OutboxRelayService service;

  OutboxRelay(OutboxRelayService service) {
    this.service = service;
  }

  @Scheduled(fixedDelayString = "${outbox.relay.interval-ms:1000}")
  void drain() {
    try {
      service.publicarPendentes();
    } catch (RuntimeException e) {
      LOG.warn("Outbox cycle failed, will retry: {}", e.toString());
    }
  }
}
