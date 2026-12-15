package br.pucrs.eventflow.checkout.config;

import br.pucrs.eventflow.checkout.application.IdempotencySettings;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Durations of the idempotency keys, from {@code eventflow.idempotencia} (US-28). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdempotencyProperties.class)
class IdempotencyConfig {

  @Bean
  IdempotencySettings idempotencySettings(IdempotencyProperties properties) {
    return new IdempotencySettings(properties.ttl(), properties.processingTimeout());
  }
}
