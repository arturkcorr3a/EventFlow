package br.pucrs.eventflow.iam.workers;

import br.pucrs.eventflow.iam.application.AuditoriaService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Imports the credential events of Keycloak into the audit trail, one import after the other with
 * {@code AUDITORIA_INTERVALO} between them (design D1 of US-17). The first import waits one
 * interval after startup.
 */
@Component
class AuditoriaImportWorker {

  private static final Logger LOG = LoggerFactory.getLogger(AuditoriaImportWorker.class);

  private final AuditoriaService auditoriaService;

  AuditoriaImportWorker(AuditoriaService auditoriaService) {
    this.auditoriaService = auditoriaService;
  }

  /**
   * One import. A failure is only logged: the cursor did not move, so the next import reads the
   * same events again.
   */
  @Scheduled(
      initialDelayString = "${eventflow.auditoria.intervalo}",
      fixedDelayString = "${eventflow.auditoria.intervalo}")
  void importEvents() {
    try {
      auditoriaService.importEvents();
    } catch (RuntimeException e) {
      LOG.warn("Could not import the credential events of Keycloak; trying again later", e);
    }
  }
}
