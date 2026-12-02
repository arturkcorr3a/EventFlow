package br.pucrs.eventflow.checkout.workers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.checkout.application.IdempotencyService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** The scheduled cleanup of expired idempotency keys (US-28, design D9). */
@ExtendWith(OutputCaptureExtension.class)
class IdempotencyKeyCleanupTest {

  final IdempotencyService service = mock(IdempotencyService.class);
  final IdempotencyKeyCleanup cleanup = new IdempotencyKeyCleanup(service);

  @Test
  void purgesTheExpiredKeys(CapturedOutput output) {
    when(service.purgeExpired()).thenReturn(2);

    cleanup.purge();

    verify(service).purgeExpired();
    assertThat(output.getOut()).contains("Removed 2 expired idempotency keys");
  }

  @Test
  void failureIsLoggedAndRetriedLater(CapturedOutput output) {
    when(service.purgeExpired()).thenThrow(new IllegalStateException("database down"));

    cleanup.purge();

    assertThat(output.getOut()).contains("Cleanup of idempotency keys failed, will retry");
  }
}
