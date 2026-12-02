package br.pucrs.eventflow.checkout.workers;

import br.pucrs.eventflow.checkout.application.EstornoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Periodically asks the gateway for the pending refunds (US-30, design D3); a failure retries. */
@Component
@ConditionalOnProperty(
    name = "eventflow.pagamento.estorno.enabled",
    havingValue = "true",
    matchIfMissing = true)
class EstornoWorker {

  private static final Logger LOG = LoggerFactory.getLogger(EstornoWorker.class);

  private final EstornoService service;

  EstornoWorker(EstornoService service) {
    this.service = service;
  }

  @Scheduled(
      initialDelayString = "${eventflow.pagamento.estorno.interval-ms:10000}",
      fixedDelayString = "${eventflow.pagamento.estorno.interval-ms:10000}")
  void refund() {
    try {
      service.estornarPendentes();
    } catch (RuntimeException e) {
      LOG.warn("Refund cycle failed, will retry: {}", e.toString());
    }
  }
}
