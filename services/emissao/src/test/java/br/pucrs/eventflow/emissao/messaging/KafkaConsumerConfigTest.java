package br.pucrs.eventflow.emissao.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.emissao.application.AssentoJaEmitidoException;
import br.pucrs.eventflow.emissao.domain.MensagemInvalidaException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.util.backoff.BackOffExecution;

/** Requirement "Retentativa com backoff e DLT" of the emissao-ingressos spec (US-34, design D2). */
class KafkaConsumerConfigTest {

  @Test
  void threeRetriesWaitingOneTwoAndFourSeconds() {
    BackOffExecution execution = KafkaConsumerConfig.backOff(Duration.ofSeconds(1)).start();

    assertThat(execution.nextBackOff()).isEqualTo(1000);
    assertThat(execution.nextBackOff()).isEqualTo(2000);
    assertThat(execution.nextBackOff()).isEqualTo(4000);
    assertThat(execution.nextBackOff()).isEqualTo(BackOffExecution.STOP);
  }

  @Test
  void invalidMessagesAndTakenSeatsAreNotRetried() {
    assertThat(KafkaConsumerConfig.NOT_RETRYABLE)
        .containsExactlyInAnyOrder(
            MensagemInvalidaException.class, AssentoJaEmitidoException.class);
  }
}
