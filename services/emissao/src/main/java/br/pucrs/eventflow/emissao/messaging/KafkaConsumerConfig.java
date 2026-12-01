package br.pucrs.eventflow.emissao.messaging;

import br.pucrs.eventflow.emissao.application.AssentoJaEmitidoException;
import br.pucrs.eventflow.emissao.domain.MensagemInvalidaException;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/**
 * Error handling of the consumers (docs/estrutura-mensageria-kafka.md, section 6.2; US-34, design
 * D2): a failed record is retried 3 times, waiting 1 s, 2 s and 4 s, and then published to {@code
 * <topic>.DLT}, in the same partition, with the origin and the exception in its headers. A message
 * that breaks the contract or a seat that already has a ticket goes there at once.
 */
@Configuration(proxyBeanMethods = false)
class KafkaConsumerConfig {

  static final int RETRIES = 3;
  static final double MULTIPLIER = 2.0;

  /** Failures that retrying does not fix. */
  static final List<Class<? extends Exception>> NOT_RETRYABLE =
      List.of(MensagemInvalidaException.class, AssentoJaEmitidoException.class);

  /** Picked up by Spring Boot for every listener container. */
  @Bean
  DefaultErrorHandler kafkaErrorHandler(
      KafkaOperations<Object, Object> kafka,
      @Value("${emissao.consumidor.backoff-inicial}") Duration backoffInicial) {
    DefaultErrorHandler handler =
        new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), backOff(backoffInicial));
    NOT_RETRYABLE.forEach(handler::addNotRetryableExceptions);
    return handler;
  }

  /** 3 retries, starting at {@code initial} and doubling: 1 s, 2 s and 4 s in production. */
  static ExponentialBackOffWithMaxRetries backOff(Duration initial) {
    ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(RETRIES);
    backOff.setInitialInterval(initial.toMillis());
    backOff.setMultiplier(MULTIPLIER);
    backOff.setMaxInterval(initial.toMillis() * 4);
    return backOff;
  }
}
