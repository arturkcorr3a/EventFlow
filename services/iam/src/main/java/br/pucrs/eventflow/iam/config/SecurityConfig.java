package br.pucrs.eventflow.iam.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Every route requires a JWT issued by the Keycloak realm, validated against its public keys.
 *
 * <p>Actuator stays open because only {@code health} is exposed (the others answer 404), and so
 * does {@code /error}, so that error responses keep their status. Rules per role come with US-14.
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
                    .anyRequest()
                    .authenticated())
        .oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
        .sessionManagement(
            session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        // Stateless API authenticated by a bearer token: no cookies, so nothing for CSRF to guard.
        .csrf(AbstractHttpConfigurer::disable)
        .build();
  }
}
