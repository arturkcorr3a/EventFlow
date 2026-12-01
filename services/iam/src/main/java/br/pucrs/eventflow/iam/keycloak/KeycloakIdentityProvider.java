package br.pucrs.eventflow.iam.keycloak;

import br.pucrs.eventflow.iam.application.IdentityProvider;
import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.InvalidSessionException;
import br.pucrs.eventflow.iam.application.ProviderTokens;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Token and logout endpoints of the Keycloak realm, called as the SPA's public client.
 *
 * <p>The authorization code is issued to the client that started the login, so the IAM redeems it
 * and renews the session as that client (design D2 of US-13). The endpoints are reached through
 * {@code keycloakUrl}, the internal address, followed by the path of the issuer.
 */
@Component
class KeycloakIdentityProvider implements IdentityProvider {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

  private final RestClient http;
  private final String clientId;
  private final JwtDecoder jwtDecoder;

  KeycloakIdentityProvider(
      JwtDecoder jwtDecoder,
      @Value("${eventflow.sessao.keycloak-url}") String keycloakUrl,
      @Value("${eventflow.sessao.issuer-uri}") String issuerUri,
      @Value("${eventflow.sessao.client-id}") String clientId) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    requests.setReadTimeout(READ_TIMEOUT);
    String realmPath = URI.create(issuerUri).getPath();
    this.http =
        RestClient.builder()
            .requestFactory(requests)
            .baseUrl(keycloakUrl.replaceAll("/+$", "") + realmPath + "/protocol/openid-connect")
            .build();
    this.clientId = clientId;
    this.jwtDecoder = jwtDecoder;
  }

  @Override
  public ProviderTokens exchangeCode(String code, String codeVerifier, String redirectUri) {
    MultiValueMap<String, String> form = form("authorization_code");
    form.add("code", code);
    form.add("code_verifier", codeVerifier);
    form.add("redirect_uri", redirectUri);
    return toProviderTokens(post("/token", form, TokenResponse.class));
  }

  @Override
  public ProviderTokens refresh(String refreshToken) {
    MultiValueMap<String, String> form = form("refresh_token");
    form.add("refresh_token", refreshToken);
    return toProviderTokens(post("/token", form, TokenResponse.class));
  }

  @Override
  public void logout(String refreshToken) {
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("client_id", clientId);
    form.add("refresh_token", refreshToken);
    post("/logout", form, Void.class);
  }

  private MultiValueMap<String, String> form(String grantType) {
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("grant_type", grantType);
    form.add("client_id", clientId);
    return form;
  }

  private <T> T post(String path, MultiValueMap<String, String> form, Class<T> type) {
    try {
      return http.post()
          .uri(path)
          .contentType(MediaType.APPLICATION_FORM_URLENCODED)
          .body(form)
          .retrieve()
          .body(type);
    } catch (RestClientResponseException e) {
      // 400 is how the OAuth token endpoint refuses a grant (invalid_grant, invalid_request).
      if (e.getStatusCode().isSameCodeAs(HttpStatus.BAD_REQUEST)) {
        throw new InvalidSessionException(
            "Keycloak refused the request to " + path + ": " + e.getResponseBodyAsString());
      }
      throw new IdentityProviderUnavailableException(
          "Keycloak answered " + e.getStatusCode() + " to " + path, e);
    } catch (ResourceAccessException e) {
      throw new IdentityProviderUnavailableException("Could not reach Keycloak at " + path, e);
    }
  }

  private ProviderTokens toProviderTokens(TokenResponse response) {
    if (response == null || response.accessToken() == null || response.refreshToken() == null) {
      throw new IdentityProviderUnavailableException("Keycloak answered without tokens", null);
    }
    String sub;
    try {
      sub = jwtDecoder.decode(response.accessToken()).getSubject();
    } catch (JwtException e) {
      throw new IdentityProviderUnavailableException(
          "Keycloak answered an access token that does not validate", e);
    }
    return new ProviderTokens(
        response.accessToken(),
        Duration.ofSeconds(response.expiresIn()),
        response.refreshToken(),
        Duration.ofSeconds(response.refreshExpiresIn()),
        sub);
  }

  /** The fields of the token endpoint's answer that the IAM uses. */
  record TokenResponse(
      @JsonProperty("access_token") String accessToken,
      @JsonProperty("expires_in") long expiresIn,
      @JsonProperty("refresh_token") String refreshToken,
      @JsonProperty("refresh_expires_in") long refreshExpiresIn) {}
}
