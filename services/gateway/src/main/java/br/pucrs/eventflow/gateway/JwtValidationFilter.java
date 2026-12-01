package br.pucrs.eventflow.gateway;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Rejects at the edge a request whose bearer token is not valid (US-14): wrong signature, expired
 * or from another issuer answers {@code 401} without reaching the service; when the public keys
 * cannot be fetched, {@code 503}.
 *
 * <p>A request without a bearer token goes on: whether the route is public, and which role it
 * needs, is up to the service that owns it, which validates the token again. The session routes of
 * the IAM are never checked, because the SPA calls them precisely when its access token has
 * expired.
 *
 * <p>Being a global filter, it runs after the gateway has applied CORS to the response, so a {@code
 * 401} still carries {@code Access-Control-Allow-Origin} and the SPA can read it and renew the
 * session.
 */
@Component
class JwtValidationFilter implements GlobalFilter, Ordered {

  private static final Pattern BEARER =
      Pattern.compile("^Bearer (?<token>[a-zA-Z0-9-._~+/]+=*)$", Pattern.CASE_INSENSITIVE);
  private static final String SESSION_PATH = "/api/iam/sessao";

  private final ReactiveJwtDecoder decoder;

  JwtValidationFilter(ReactiveJwtDecoder decoder) {
    this.decoder = decoder;
  }

  @Override
  public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
    String authorization = exchange.getRequest().getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
    if (!isBearer(authorization) || isSessionRoute(exchange)) {
      return chain.filter(exchange);
    }
    Matcher matcher = BEARER.matcher(authorization.trim());
    if (!matcher.matches()) {
      return reject(exchange, HttpStatus.UNAUTHORIZED);
    }
    return decoder
        .decode(matcher.group("token"))
        .map(jwt -> HttpStatus.OK)
        // A bad token is the client's fault; any other failure of the decoder means the keys could
        // not be fetched (the provider is down or unreachable). Errors of the chain are not caught.
        .onErrorResume(
            error ->
                Mono.just(
                    error instanceof BadJwtException
                        ? HttpStatus.UNAUTHORIZED
                        : HttpStatus.SERVICE_UNAVAILABLE))
        .flatMap(
            status -> status == HttpStatus.OK ? chain.filter(exchange) : reject(exchange, status));
  }

  @Override
  public int getOrder() {
    // Right after ServiceUnavailableFilter, before any routing.
    return Ordered.HIGHEST_PRECEDENCE + 1;
  }

  private static boolean isBearer(String authorization) {
    return authorization != null && authorization.trim().regionMatches(true, 0, "Bearer", 0, 6);
  }

  private static boolean isSessionRoute(ServerWebExchange exchange) {
    String path = exchange.getRequest().getPath().pathWithinApplication().value();
    return path.equals(SESSION_PATH) || path.startsWith(SESSION_PATH + "/");
  }

  private static Mono<Void> reject(ServerWebExchange exchange, HttpStatus status) {
    exchange.getResponse().setStatusCode(status);
    if (status == HttpStatus.UNAUTHORIZED) {
      exchange
          .getResponse()
          .getHeaders()
          .set(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\"");
    }
    return exchange.getResponse().setComplete();
  }
}
