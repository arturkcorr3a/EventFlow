package br.pucrs.eventflow.checkout.gatewaypagamento;

import br.pucrs.eventflow.checkout.application.GatewayPagamento;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The payment simulator of US-29 over HTTP, at the internal address {@code
 * eventflow.pagamento.gateway.url} (US-30, design D8 and D11). A charge waits at most the
 * configured timeout and goes through the circuit breaker: errors {@code 5xx}, timeouts and
 * connection failures count as failures; a {@code 4xx} is a refusal of the request and does not.
 * The refund does not go through the circuit (design D11).
 */
@Component
class HttpGatewayPagamento implements GatewayPagamento {

  static final String COBRANCAS = "/api/simulador-pagamento/cobrancas";
  static final String IDEMPOTENCY_KEY = "Idempotency-Key";

  private static final Logger LOG = LoggerFactory.getLogger(HttpGatewayPagamento.class);

  private final RestClient http;
  private final String urlRetorno;
  private final CircuitBreaker circuitBreaker;

  HttpGatewayPagamento(
      @Value("${eventflow.pagamento.gateway.url}") String baseUrl,
      @Value("${eventflow.pagamento.gateway.url-retorno}") String urlRetorno,
      @Value("${eventflow.pagamento.gateway.connect-timeout}") Duration connectTimeout,
      @Value("${eventflow.pagamento.gateway.timeout}") Duration timeout,
      CircuitBreaker gatewayPagamentoCircuitBreaker) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    requests.setReadTimeout(timeout);
    this.http = RestClient.builder().requestFactory(requests).baseUrl(baseUrl).build();
    this.urlRetorno = urlRetorno;
    this.circuitBreaker = gatewayPagamentoCircuitBreaker;
  }

  @Override
  public boolean aceitaChamadas() {
    // Acquiring also moves an open circuit to half-open once its wait is over.
    if (circuitBreaker.tryAcquirePermission()) {
      circuitBreaker.releasePermission();
      return true;
    }
    return false;
  }

  @Override
  public ResultadoCobranca cobrar(Cobranca cobranca) {
    if (!circuitBreaker.tryAcquirePermission()) {
      return new NaoEnviada("circuit breaker open");
    }
    long start = System.nanoTime();
    Resposta resposta;
    try {
      resposta = send(cobranca);
    } catch (RestClientException e) {
      // Timeouts and connection failures: the gateway is slow or down.
      resposta = new Resposta(classify(e), true);
    } catch (RuntimeException e) {
      circuitBreaker.onError(elapsed(start), TimeUnit.NANOSECONDS, e);
      throw e;
    }
    if (resposta.falhaDoGateway()) {
      circuitBreaker.onError(
          elapsed(start),
          TimeUnit.NANOSECONDS,
          new GatewayFailure(resposta.resultado().toString()));
    } else {
      circuitBreaker.onSuccess(elapsed(start), TimeUnit.NANOSECONDS);
    }
    LOG.info("Charge of payment {}: {}", cobranca.pagamentoId(), resposta.resultado());
    return resposta.resultado();
  }

  @Override
  public boolean estornar(String transacaoId, String idempotencyKey) {
    try {
      HttpStatus status =
          http.post()
              .uri(COBRANCAS + "/{transacaoId}/estornos", transacaoId)
              .header(IDEMPOTENCY_KEY, idempotencyKey)
              .exchange(
                  (request, response) -> HttpStatus.resolve(response.getStatusCode().value()));
      if (status == HttpStatus.OK) {
        return true;
      }
      LOG.warn("Refund of charge {} answered {}", transacaoId, status);
      return false;
    } catch (RestClientException e) {
      LOG.warn("Refund of charge {} failed: {}", transacaoId, e.toString());
      return false;
    }
  }

  private Resposta send(Cobranca cobranca) {
    Map<String, Object> body =
        Map.of(
            "referencia", cobranca.pagamentoId().toString(),
            "valor", cobranca.valor(),
            "numeroCartao", cobranca.numeroCartao(),
            "urlRetorno", urlRetorno);
    return http.post()
        .uri(COBRANCAS)
        .header(IDEMPOTENCY_KEY, cobranca.pagamentoId().toString())
        .contentType(MediaType.APPLICATION_JSON)
        .body(body)
        .exchange(
            (request, response) -> {
              int status = response.getStatusCode().value();
              if (status == HttpStatus.ACCEPTED.value()) {
                CobrancaJson aceita = response.bodyTo(CobrancaJson.class);
                if (aceita == null || aceita.transacaoId() == null) {
                  return new Resposta(new Falhou("202 without transacaoId"), true);
                }
                return new Resposta(new Aceita(aceita.transacaoId()), false);
              }
              // A 4xx is a refusal of this request, not a sign that the gateway is down.
              return new Resposta(new Falhou("status " + status), status >= 500);
            });
  }

  /** A network failure: before the request left (not sent) or while waiting for the answer. */
  private static ResultadoCobranca classify(RestClientException e) {
    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
      if (cause instanceof HttpConnectTimeoutException
          || cause instanceof ConnectException
          || cause instanceof UnresolvedAddressException) {
        return new NaoEnviada(cause.toString());
      }
      if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
        return new SemResposta(cause.toString());
      }
    }
    // Another I/O failure after the request may have reached the gateway: the webhook decides.
    Throwable io = e.getCause() instanceof IOException ? e.getCause() : e;
    return new SemResposta(io.toString());
  }

  private static long elapsed(long start) {
    return System.nanoTime() - start;
  }

  /** A charge result and whether the circuit breaker counts it as a failure of the gateway. */
  private record Resposta(ResultadoCobranca resultado, boolean falhaDoGateway) {}

  /** Body of the {@code 202} answer to a charge; only the field the Checkout needs. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record CobrancaJson(String transacaoId, BigDecimal valor) {}

  /** What the circuit breaker records for a failed call. */
  static final class GatewayFailure extends RuntimeException {

    private static final long serialVersionUID = 1L;

    GatewayFailure(String message) {
      super(message, null, false, false);
    }
  }
}
