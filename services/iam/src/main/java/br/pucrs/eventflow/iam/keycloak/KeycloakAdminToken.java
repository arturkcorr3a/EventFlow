package br.pucrs.eventflow.iam.keycloak;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * The access token of the service account of the confidential client {@code eventflow-iam}, used by
 * every adapter of the Keycloak Admin API (design D7 of US-16), and the addresses of that API.
 *
 * <p>The token comes from the client credentials grant with the {@code kc-admin-api} scope, which
 * adds the audience the Admin API requires since Keycloak 26.8, and is reused until shortly before
 * it expires. An adapter whose call is refused with 401 calls {@link #forget()}, so the next call
 * asks for a new one. Keycloak is reached through {@code keycloakUrl}, the internal address,
 * followed by the path of the issuer, as in {@link KeycloakIdentityProvider}.
 */
@Component
class KeycloakAdminToken {

  static final String ADMIN_API_SCOPE = "kc-admin-api";

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

  /** A token this close to expiring is renewed before use. */
  private static final Duration TOKEN_MARGIN = Duration.ofSeconds(30);

  private final RestClient http;
  private final Clock clock;
  private final String tokenEndpoint;
  private final String adminRealmUrl;
  private final String clientId;
  private final String clientSecret;

  private String token;
  private Instant renewAt = Instant.MIN;

  @Autowired
  KeycloakAdminToken(
      Clock clock,
      @Value("${eventflow.keycloak-admin.keycloak-url}") String keycloakUrl,
      @Value("${eventflow.keycloak-admin.issuer-uri}") String issuerUri,
      @Value("${eventflow.keycloak-admin.client-id}") String clientId,
      @Value("${eventflow.keycloak-admin.client-secret}") String clientSecret) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    requests.setReadTimeout(READ_TIMEOUT);
    this.http = RestClient.builder().requestFactory(requests).build();
    this.clock = clock;
    String base = keycloakUrl.replaceAll("/+$", "");
    String realmPath = URI.create(issuerUri).getPath();
    this.tokenEndpoint = base + realmPath + "/protocol/openid-connect/token";
    this.adminRealmUrl = base + "/admin" + realmPath;
    this.clientId = clientId;
    this.clientSecret = clientSecret;
  }

  /** The base address of the Admin API for the realm: {@code <keycloak>/admin/realms/<realm>}. */
  String adminRealmUrl() {
    return adminRealmUrl;
  }

  /** The access token of the service account, renewed shortly before it expires. */
  synchronized String get() {
    Instant now = clock.instant();
    if (token != null && now.isBefore(renewAt)) {
      return token;
    }
    if (clientSecret == null || clientSecret.isBlank()) {
      throw new IdentityProviderUnavailableException(
          "KEYCLOAK_CLIENT_SECRET is not set: the Keycloak Admin API cannot be used", null);
    }
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("grant_type", "client_credentials");
    form.add("client_id", clientId);
    form.add("client_secret", clientSecret);
    form.add("scope", ADMIN_API_SCOPE);
    TokenResponse response;
    try {
      response =
          http.post()
              .uri(tokenEndpoint)
              .contentType(MediaType.APPLICATION_FORM_URLENCODED)
              .body(form)
              .retrieve()
              .body(TokenResponse.class);
    } catch (RestClientResponseException e) {
      throw new IdentityProviderUnavailableException(
          "Keycloak refused the client credentials of " + clientId + " (" + e.getStatusCode() + ")",
          e);
    } catch (ResourceAccessException e) {
      throw new IdentityProviderUnavailableException("Could not reach Keycloak for a token", e);
    } catch (RestClientException e) {
      throw new IdentityProviderUnavailableException("Keycloak answered without a token", e);
    }
    if (response == null || response.accessToken() == null) {
      throw new IdentityProviderUnavailableException("Keycloak answered without a token", null);
    }
    token = response.accessToken();
    long expiresIn = response.expiresIn() == null ? 0 : response.expiresIn();
    renewAt = now.plusSeconds(expiresIn).minus(TOKEN_MARGIN);
    return token;
  }

  /** Drops the token, which the Admin API refused: the next call asks for a new one. */
  synchronized void forget() {
    token = null;
  }

  /** The fields of the token endpoint's answer that the admin calls use. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record TokenResponse(
      @JsonProperty("access_token") String accessToken,
      @JsonProperty("expires_in") Long expiresIn) {}
}
