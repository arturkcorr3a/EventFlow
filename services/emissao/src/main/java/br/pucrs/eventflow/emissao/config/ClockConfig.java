package br.pucrs.eventflow.emissao.config;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * System clock in UTC, injected where the current instant is needed, and the scheduler switch of
 * the outbox relay (US-34).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class ClockConfig {

  @Bean
  @ConditionalOnMissingBean
  Clock clock() {
    return Clock.systemUTC();
  }
}
