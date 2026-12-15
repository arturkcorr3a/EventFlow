package br.pucrs.eventflow.inventario.config;

import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** System clock in UTC, injected where the current instant is needed, and the scheduler switch. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class ClockConfig {

  @Bean
  // Integration tests register a clock they move forward (US-23, design D7).
  @ConditionalOnMissingBean(Clock.class)
  Clock clock() {
    return Clock.systemUTC();
  }
}
