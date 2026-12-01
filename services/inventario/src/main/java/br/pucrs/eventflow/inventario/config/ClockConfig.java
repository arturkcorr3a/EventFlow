package br.pucrs.eventflow.inventario.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** System clock in UTC, injected where the current instant is needed, and the scheduler switch. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class ClockConfig {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }
}
