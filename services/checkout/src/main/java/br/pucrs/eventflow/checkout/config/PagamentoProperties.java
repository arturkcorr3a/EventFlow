package br.pucrs.eventflow.checkout.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code eventflow.pagamento} block of {@code application.yaml} (US-30). The webhook secret is
 * not here: it is read on its own, so that it never shows up in a printed record.
 *
 * @param margemInicio how much must be left before the deadline to start a payment
 * @param margemConfirmacao how long before the deadline an approval still pays the order
 * @param circuitBreaker the circuit breaker of the gateway client
 * @param estorno the refund worker
 */
@ConfigurationProperties("eventflow.pagamento")
record PagamentoProperties(
    Duration margemInicio,
    Duration margemConfirmacao,
    CircuitBreaker circuitBreaker,
    Estorno estorno) {

  /**
   * Circuit breaker over the last calls to the gateway (design D11).
   *
   * @param slidingWindowSize how many of the last calls are considered
   * @param minimumNumberOfCalls calls needed before the failure rate is evaluated
   * @param failureRateThreshold percentage of failures that opens the circuit
   * @param waitDurationInOpenState how long the circuit stays open before trial calls
   * @param permittedCallsInHalfOpenState trial calls allowed while half open
   */
  record CircuitBreaker(
      int slidingWindowSize,
      int minimumNumberOfCalls,
      float failureRateThreshold,
      Duration waitDurationInOpenState,
      int permittedCallsInHalfOpenState) {}

  /**
   * The refund worker (design D3).
   *
   * @param lote how many pending refunds one run handles
   */
  record Estorno(int lote) {}
}
