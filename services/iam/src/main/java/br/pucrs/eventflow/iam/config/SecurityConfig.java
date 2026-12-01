package br.pucrs.eventflow.iam.config;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.convert.converter.Converter;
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
 * Every route requires a JWT issued by the Keycloak realm, validated against its public keys, and
 * each realm role of the token becomes a {@code ROLE_} authority. The administration routes ({@code
 * /api/iam/admin/**}) require {@code ADMIN} (US-14).
 *
 * <p>Actuator stays open because only {@code health} is exposed (the others answer 404), and so
 * does {@code /error}, so that error responses keep their status.
 *
 * <p>The session routes ({@code /api/iam/sessao}) have a chain of their own, without the resource
 * server: they are authenticated by the session cookie, and are called precisely when the access
 * token has expired, so a stale {@code Authorization} header must not get them refused (US-13).
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

  @Bean
  @Order(1)
  SecurityFilterChain sessaoFilterChain(HttpSecurity http) throws Exception {
    return http.securityMatcher("/api/iam/sessao", "/api/iam/sessao/**")
        .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        // SameSite=Strict keeps other sites from sending the cookie; CORS limits the origins.
        .csrf(AbstractHttpConfigurer::disable)
        .build();
  }

  @Bean
  @Order(2)
  SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
    return http.authorizeHttpRequests(
            requests ->
                requests
                    .requestMatchers("/actuator/**", "/error")
                    .permitAll()
                    .requestMatchers("/api/iam/admin/**")
                    .hasRole("ADMIN")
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
