package br.pucrs.eventflow.iam.keycloak;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.RoleAdmin;
import br.pucrs.eventflow.iam.domain.Papel;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Realm roles of the accounts, changed through the Keycloak Admin API as the service account of the
 * confidential client {@code eventflow-iam} (design D5 of US-15).
 *
 * <p>Each call gets a token by client credentials, with the {@code kc-admin-api} scope, reads the
 * representation of the role and adds it to or removes it from the account's realm role mappings.
 * Keycloak answers 204 to both even when nothing changes, so the operations are idempotent. As in
 * {@link KeycloakIdentityProvider}, Keycloak is reached through {@code keycloakUrl}, the internal
 * address, and the realm comes from the path of the issuer.
 */
@Component
class KeycloakRoleAdmin implements RoleAdmin {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
  private static final String ADMIN_API_SCOPE = "kc-admin-api";

  private final RestClient http;
  private final String realmPath;
  private final String clientId;
  private final String clientSecret;

  KeycloakRoleAdmin(
      @Value("${eventflow.keycloak-admin.keycloak-url}") String keycloakUrl,
      @Value("${eventflow.keycloak-admin.issuer-uri}") String issuerUri,
      @Value("${eventflow.keycloak-admin.client-id}") String clientId,
      @Value("${eventflow.keycloak-admin.client-secret}") String clientSecret) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    requests.setReadTimeout(READ_TIMEOUT);
    this.http =
        RestClient.builder()
            .requestFactory(requests)
            .baseUrl(keycloakUrl.replaceAll("/+$", ""))
            .build();
    this.realmPath = URI.create(issuerUri).getPath();
    this.clientId = clientId;
    this.clientSecret = clientSecret;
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
    String token = serviceAccountToken();
    Map<?, ?> role =
        call(
            "role " + papel,
            () ->
                http.get()
                    .uri("/admin" + realmPath + "/roles/{role}", papel.name())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(Map.class));
    call(
        method + " role mapping of " + keycloakId,
        () ->
            http.method(method)
                .uri("/admin" + realmPath + "/users/{id}/role-mappings/realm", keycloakId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(List.of(role))
                .retrieve()
                .toBodilessEntity());
  }

  private String serviceAccountToken() {
    if (clientSecret == null || clientSecret.isBlank()) {
      throw new IdentityProviderUnavailableException(
          "KEYCLOAK_CLIENT_SECRET is not set: the Keycloak Admin API cannot be used", null);
    }
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("grant_type", "client_credentials");
    form.add("client_id", clientId);
    form.add("client_secret", clientSecret);
    // Since Keycloak 26.8 the Admin API only accepts tokens with its audience, which the
    // kc-admin-api client scope adds (optional scope of eventflow-iam in the realm).
    form.add("scope", ADMIN_API_SCOPE);
    TokenResponse response =
        call(
            "service account token",
            () ->
                http.post()
                    .uri(realmPath + "/protocol/openid-connect/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class));
    if (response == null || response.accessToken() == null) {
      throw new IdentityProviderUnavailableException("Keycloak answered without a token", null);
    }
    return response.accessToken();
  }

  /** Any refusal or failure of Keycloak means the role could not be changed now. */
  private static <T> T call(String what, Supplier<T> request) {
    try {
      return request.get();
    } catch (RestClientResponseException e) {
      throw new IdentityProviderUnavailableException(
          "Keycloak answered " + e.getStatusCode() + " to the " + what, e);
    } catch (ResourceAccessException e) {
      throw new IdentityProviderUnavailableException("Could not reach Keycloak for the " + what, e);
    }
  }

  /** The field of the token endpoint's answer that the admin calls use. */
  record TokenResponse(@JsonProperty("access_token") String accessToken) {}
}
