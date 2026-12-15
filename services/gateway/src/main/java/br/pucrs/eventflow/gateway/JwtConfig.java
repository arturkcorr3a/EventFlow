package br.pucrs.eventflow.gateway;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

/**
 * Decoder of the access tokens of the Keycloak realm: signature checked against the public keys
 * (JWKS, fetched on first use and cached), plus expiration and issuer.
 */
@Configuration(proxyBeanMethods = false)
class JwtConfig {

  @Bean
  ReactiveJwtDecoder jwtDecoder(
      @Value("${eventflow.jwt.issuer-uri}") String issuerUri,
      @Value("${eventflow.jwt.jwk-set-uri}") String jwkSetUri) {
    NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwkSetUri).build();
    decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuerUri));
    return decoder;
  }
}
