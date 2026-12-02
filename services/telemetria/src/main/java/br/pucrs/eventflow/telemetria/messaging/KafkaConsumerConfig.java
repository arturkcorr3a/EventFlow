package br.pucrs.eventflow.telemetria.messaging;

import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/**
 * Configures exponential backoff retries (1 s, 2 s, 4 s) and dead letter routing to {@code
 * <topic>.DLT} on the same partition (docs/estrutura-mensageria-kafka.md §6.2).
 */
@Configuration(proxyBeanMethods = false)
class KafkaConsumerConfig {

  @Bean
  CommonErrorHandler kafkaErrorHandler(
      KafkaTemplate<String, String> kafkaTemplate,
      @Value("${eventflow.telemetria.kafka.retry.initial-interval-ms:1000}") long initialIntervalMs,
      @Value("${eventflow.telemetria.kafka.retry.multiplier:2.0}") double multiplier,
      @Value("${eventflow.telemetria.kafka.retry.max-attempts:3}") int maxAttempts) {
    DeadLetterPublishingRecoverer recoverer =
        new DeadLetterPublishingRecoverer(
            kafkaTemplate,
            (record, ex) -> new TopicPartition(record.topic() + ".DLT", record.partition()));

    ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(maxAttempts);
    backOff.setInitialInterval(initialIntervalMs);
    backOff.setMultiplier(multiplier);

    DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
    handler.addNotRetryableExceptions(
        MensagemInvalidaException.class, TelemetriaInvalidaException.class);
    return handler;
  }
}
