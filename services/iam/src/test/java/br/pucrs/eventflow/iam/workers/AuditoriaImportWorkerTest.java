package br.pucrs.eventflow.iam.workers;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.iam.application.AuditoriaService;
import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import org.junit.jupiter.api.Test;

/** The scheduled import survives a failure, so the next run tries again. */
class AuditoriaImportWorkerTest {

  private final AuditoriaService service = mock(AuditoriaService.class);
  private final AuditoriaImportWorker worker = new AuditoriaImportWorker(service);

  @Test
  void failureIsLoggedAndTheNextRunTriesAgain() {
    when(service.importEvents())
        .thenThrow(new IdentityProviderUnavailableException("down", null))
        .thenReturn(3);

    assertThatCode(worker::importEvents).doesNotThrowAnyException();
    assertThatCode(worker::importEvents).doesNotThrowAnyException();

    verify(service, times(2)).importEvents();
  }
}
