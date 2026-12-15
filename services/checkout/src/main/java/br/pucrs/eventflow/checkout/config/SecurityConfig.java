package br.pucrs.eventflow.checkout.config;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Validates the Keycloak JWT and turns each realm role into a {@code ROLE_} authority (US-14). The
 * role prefixes apply: {@code admin/**} requires {@code ADMIN}, {@code organizador/**} requires
 * {@code ORGANIZADOR} and {@code operador/**} requires {@code OPERADOR}, with no role standing in
 * for another; any other route takes a valid token of any role. Only the health check and the
 * payment webhook are open: the webhook is authenticated by its HMAC signature, checked by its
 * controller, and is not routed by the API Gateway (US-30, design D4 and D5).
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

  @Bean
  SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    return http.authorizeHttpRequests(
            requests ->
                requests
                    .requestMatchers("/actuator/**", "/error")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/internal/webhooks/pagamentos")
                    .permitAll()
                    .requestMatchers("/api/checkout/admin/**")
                    .hasRole("ADMIN")
                    .requestMatchers("/api/checkout/organizador/**")
                    .hasRole("ORGANIZADOR")
                    .requestMatchers("/api/checkout/operador/**")
                    .hasRole("OPERADOR")
                    .anyRequest()
                    .authenticated())
        .oauth2ResourceServer(
            oauth2 -> oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(roleConverter())))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        // Stateless API authenticated by a bearer token: no cookies, so nothing for CSRF to guard.
        .csrf(AbstractHttpConfigurer::disable)
        .build();
  }

  private static Converter<Jwt, AbstractAuthenticationToken> roleConverter() {
    JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(SecurityConfig::realmRoles);
    return converter;
  }

  /** The roles in {@code realm_access.roles}; a token without them has no authority. */
  private static Collection<GrantedAuthority> realmRoles(Jwt jwt) {
    Object access = jwt.getClaim("realm_access");
    if (access instanceof Map<?, ?> map && map.get("roles") instanceof List<?> roles) {
      return roles.stream()
          .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role))
          .toList();
    }
    return List.of();
  }
}
