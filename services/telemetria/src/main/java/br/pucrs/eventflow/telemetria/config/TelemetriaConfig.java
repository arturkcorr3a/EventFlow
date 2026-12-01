package br.pucrs.eventflow.telemetria.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Shared infrastructure beans for the telemetry service. */
@Configuration(proxyBeanMethods = false)
class TelemetriaConfig {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }
}
