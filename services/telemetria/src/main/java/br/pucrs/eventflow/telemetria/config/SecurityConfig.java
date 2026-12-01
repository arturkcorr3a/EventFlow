package br.pucrs.eventflow.telemetria.config;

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
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Validates the Keycloak JWT and turns each realm role into a {@code ROLE_} authority (US-14). The
 * role prefixes apply: {@code admin/**} requires {@code ADMIN}, {@code organizador/**} requires
 * {@code ORGANIZADOR} and {@code operador/**} requires {@code OPERADOR}, with no role standing in
 * for another; any other route takes a valid token of any role. Only the health check and {@code
 * POST /api/telemetria/navegacao} (US-41) are public.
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
                    .requestMatchers(HttpMethod.POST, "/api/telemetria/navegacao")
                    .permitAll()
                    .requestMatchers("/api/telemetria/admin/**")
                    .hasRole("ADMIN")
                    .requestMatchers("/api/telemetria/organizador/**")
                    .hasRole("ORGANIZADOR")
                    .requestMatchers("/api/telemetria/operador/**")
                    .hasRole("OPERADOR")
                    .anyRequest()
                    .authenticated())
        .oauth2ResourceServer(
            oauth2 ->
                oauth2
                    .bearerTokenResolver(webSocketAwareBearerTokenResolver())
                    .jwt(jwt -> jwt.jwtAuthenticationConverter(roleConverter())))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        // Stateless API authenticated by a bearer token: no cookies, so nothing for CSRF to guard.
        .csrf(AbstractHttpConfigurer::disable)
        .build();
  }

  /**
   * Resolves bearer tokens from the Authorization header everywhere, and also allows the {@code
   * access_token} query parameter strictly on WebSocket upgrade routes ({@code *&#47;ws}) because
   * browser WebSocket clients cannot attach custom Authorization headers (US-43.3).
   */
  private static BearerTokenResolver webSocketAwareBearerTokenResolver() {
    DefaultBearerTokenResolver headerOnly = new DefaultBearerTokenResolver();
    DefaultBearerTokenResolver headerOrQuery = new DefaultBearerTokenResolver();
    headerOrQuery.setAllowUriQueryParameter(true);
    return request -> {
      String path = request.getRequestURI();
      if (path != null && (path.endsWith("/ws") || path.endsWith("/ws/"))) {
        return headerOrQuery.resolve(request);
      }
      return headerOnly.resolve(request);
    };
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
