package br.pucrs.eventflow.inventario.messaging;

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
 * Retries a failed message with exponential backoff (1 s, 2 s and 4 s by default) and then
 * publishes it to {@code <topic>.DLT} on the same partition; invalid messages go there at once
 * (docs/estrutura-mensageria-kafka.md §6.2; US-32, design D7).
 */
@Configuration(proxyBeanMethods = false)
class KafkaConsumerConfig {

  @Bean
  CommonErrorHandler kafkaErrorHandler(
      KafkaTemplate<String, String> kafkaTemplate,
      @Value("${consumer.retry.initial-interval-ms:1000}") long initialIntervalMs,
      @Value("${consumer.retry.multiplier:2.0}") double multiplier,
      @Value("${consumer.retry.max-attempts:3}") int maxAttempts) {
    DeadLetterPublishingRecoverer recoverer =
        new DeadLetterPublishingRecoverer(
            kafkaTemplate,
            (record, ex) -> new TopicPartition(record.topic() + ".DLT", record.partition()));

    ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(maxAttempts);
    backOff.setInitialInterval(initialIntervalMs);
    backOff.setMultiplier(multiplier);

    DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
    handler.addNotRetryableExceptions(MensagemInvalidaException.class);
    return handler;
  }
}
