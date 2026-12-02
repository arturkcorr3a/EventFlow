package br.pucrs.eventflow.emissao.workers;

import br.pucrs.eventflow.emissao.application.EnvioComprovanteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends the due receipt e-mails periodically, up to {@link #BATCH} per cycle, each in its own
 * transaction (US-36, design D4). A failing cycle is logged and tried again.
 */
@Component
@ConditionalOnProperty(
    name = "emissao.notificacao.envio.enabled",
    havingValue = "true",
    matchIfMissing = true)
class EnvioComprovanteWorker {

  static final int BATCH = 20;

  private static final Logger LOG = LoggerFactory.getLogger(EnvioComprovanteWorker.class);

  private final EnvioComprovanteService service;

  EnvioComprovanteWorker(EnvioComprovanteService service) {
    this.service = service;
  }

  @Scheduled(fixedDelayString = "${emissao.notificacao.intervalo}")
  void enviar() {
    try {
      int tentadas = 0;
      while (tentadas < BATCH && service.enviarProxima()) {
        tentadas++;
      }
    } catch (RuntimeException e) {
      LOG.warn("Receipt cycle failed, will retry: {}", e.toString());
    }
  }
}
