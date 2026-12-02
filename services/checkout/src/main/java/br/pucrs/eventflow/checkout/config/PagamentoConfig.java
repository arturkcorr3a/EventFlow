package br.pucrs.eventflow.checkout.config;

import br.pucrs.eventflow.checkout.application.PagamentoSettings;
import br.pucrs.eventflow.checkout.application.WebhookSignature;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Deadlines, webhook signature and circuit breaker of the payment (US-30). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PagamentoProperties.class)
class PagamentoConfig {

  private static final Logger LOG = LoggerFactory.getLogger(PagamentoConfig.class);

  @Bean
  PagamentoSettings pagamentoSettings(PagamentoProperties properties) {
    return new PagamentoSettings(
        properties.margemInicio(), properties.margemConfirmacao(), properties.estorno().lote());
  }

  /**
   * Checker of the webhook signature (design D5). Validated at startup: a secret shorter than 32
   * bytes stops the service with the name of the variable; a missing one is already refused by
   * {@link RequiredEnvironmentVariables}.
   */
  @Bean
  WebhookSignature webhookSignature(
      @Value("${eventflow.pagamento.webhook.secret:}") String secret) {
    return new WebhookSignature(secret);
  }

  /**
   * Circuit breaker of the gateway client (design D11): a bean, so that integration tests can reset
   * it, with its state changes in the log.
   */
  @Bean
  CircuitBreaker gatewayPagamentoCircuitBreaker(PagamentoProperties properties) {
    PagamentoProperties.CircuitBreaker settings = properties.circuitBreaker();
    CircuitBreaker circuitBreaker =
        CircuitBreaker.of(
            "gateway-pagamento",
            CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(settings.slidingWindowSize())
                .minimumNumberOfCalls(settings.minimumNumberOfCalls())
                .failureRateThreshold(settings.failureRateThreshold())
                .waitDurationInOpenState(settings.waitDurationInOpenState())
                .permittedNumberOfCallsInHalfOpenState(settings.permittedCallsInHalfOpenState())
                .build());
    circuitBreaker
        .getEventPublisher()
        .onStateTransition(
            event ->
                LOG.warn("Circuit breaker of the payment gateway: {}", event.getStateTransition()));
    return circuitBreaker;
  }
}
