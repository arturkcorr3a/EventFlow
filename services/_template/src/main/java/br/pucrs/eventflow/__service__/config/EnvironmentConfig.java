package br.pucrs.eventflow.__service__.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Checks on the runtime environment of the service. */
@Configuration(proxyBeanMethods = false)
class EnvironmentConfig {

  @Bean
  static RequiredEnvironmentVariables requiredEnvironmentVariables() {
    return new RequiredEnvironmentVariables();
  }
}
