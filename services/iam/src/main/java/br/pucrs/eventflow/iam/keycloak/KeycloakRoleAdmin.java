package br.pucrs.eventflow.iam.keycloak;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.RoleAdmin;
import br.pucrs.eventflow.iam.domain.Papel;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Realm roles of the accounts, changed through the Keycloak Admin API as the service account of the
 * confidential client {@code eventflow-iam} (design D5 of US-15).
 *
 * <p>Each change reads the representation of the role and adds it to or removes it from the
 * account's realm role mappings. Keycloak answers 204 to both even when nothing changes, so the
 * operations are idempotent. The token of the service account comes from {@link
 * KeycloakAdminToken}, shared with the other adapters of the Admin API (design D7 of US-16).
 */
@Component
class KeycloakRoleAdmin implements RoleAdmin {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

  private final RestClient http;
  private final KeycloakAdminToken token;

  @Autowired
  KeycloakRoleAdmin(KeycloakAdminToken token) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    requests.setReadTimeout(READ_TIMEOUT);
    this.http =
        RestClient.builder().requestFactory(requests).baseUrl(token.adminRealmUrl()).build();
    this.token = token;
  }

  /** A role admin with a token of its own, for the tests of this class. */
  KeycloakRoleAdmin(String keycloakUrl, String issuerUri, String clientId, String clientSecret) {
    this(new KeycloakAdminToken(Clock.systemUTC(), keycloakUrl, issuerUri, clientId, clientSecret));
  }

  @Override
  public void grant(UUID keycloakId, Papel papel) {
    changeMapping(HttpMethod.POST, keycloakId, papel);
  }

  @Override
  public void revoke(UUID keycloakId, Papel papel) {
    changeMapping(HttpMethod.DELETE, keycloakId, papel);
  }

  private void changeMapping(HttpMethod method, UUID keycloakId, Papel papel) {
    String bearer = "Bearer " + token.get();
    Map<?, ?> role =
        call(
            "role " + papel,
            () ->
                http.get()
                    .uri("/roles/{role}", papel.name())
                    .header(HttpHeaders.AUTHORIZATION, bearer)
                    .retrieve()
                    .body(Map.class));
    call(
        method + " role mapping of " + keycloakId,
        () ->
            http.method(method)
                .uri("/users/{id}/role-mappings/realm", keycloakId)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .body(List.of(role))
                .retrieve()
                .toBodilessEntity());
  }

  /** Any refusal or failure of Keycloak means the role could not be changed now. */
  private <T> T call(String what, Supplier<T> request) {
    try {
      return request.get();
    } catch (RestClientResponseException e) {
      if (e.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
        token.forget();
      }
      throw new IdentityProviderUnavailableException(
          "Keycloak answered " + e.getStatusCode() + " to the " + what, e);
    } catch (ResourceAccessException e) {
      throw new IdentityProviderUnavailableException("Could not reach Keycloak for the " + what, e);
    }
  }
}
