package br.pucrs.eventflow.gateway;

import java.net.ConnectException;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Turns a connection failure to the target service into {@code 503 Service Unavailable}.
 *
 * <p>Without this filter, a refused connection becomes {@code 500}. Spring Boot's default error
 * body includes neither the exception message nor the stack trace, so the internal address does not
 * leak.
 */
@Component
class ServiceUnavailableFilter implements GlobalFilter, Ordered {

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    return chain
        .filter(exchange)
        .onErrorMap(
            ConnectException.class,
            error -> new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, null, error));
  }

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }
}
