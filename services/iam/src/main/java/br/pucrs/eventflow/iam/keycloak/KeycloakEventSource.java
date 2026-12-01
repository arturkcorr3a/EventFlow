package br.pucrs.eventflow.iam.keycloak;

import br.pucrs.eventflow.iam.application.IdentityEventSource;
import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.domain.AdminEvent;
import br.pucrs.eventflow.iam.domain.UserEvent;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * Events of the Keycloak realm, read through the Admin API ({@code /admin/realms/<realm>/events}
 * and {@code /admin-events}) with the service account of the {@code eventflow-iam} client (design
 * D1, D2 and D8 of US-17).
 *
 * <p>The token comes from the client credentials grant with the {@code kc-admin-api} scope, which
 * adds the audience the Admin API requires since Keycloak 26.8, and is reused until shortly before
 * it expires. Both endpoints are reached through {@code keycloakUrl}, the internal address,
 * followed by the path of the issuer, as in {@link KeycloakIdentityProvider}.
 */
@Component
class KeycloakEventSource implements IdentityEventSource {

  static final String ADMIN_API_SCOPE = "kc-admin-api";

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

  /** A token this close to expiring is renewed before use. */
  private static final Duration TOKEN_MARGIN = Duration.ofSeconds(30);

  private final RestClient http;
  private final JsonMapper json;
  private final Clock clock;
  private final String tokenEndpoint;
  private final String adminRealmUrl;
  private final String clientId;
  private final String clientSecret;

  private String token;
  private Instant tokenRenewAt = Instant.MIN;

  KeycloakEventSource(
      JsonMapper json,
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
    this.json = json;
    this.clock = clock;
    String base = keycloakUrl.replaceAll("/+$", "");
    String realmPath = URI.create(issuerUri).getPath();
    this.tokenEndpoint = base + realmPath + "/protocol/openid-connect/token";
    this.adminRealmUrl = base + "/admin" + realmPath;
    this.clientId = clientId;
    this.clientSecret = clientSecret;
  }

  @Override
  public List<UserEvent> userEvents(Instant from, int first, int max) {
    return read("/events", from, first, max, this::toUserEvent);
  }

  @Override
  public List<AdminEvent> adminEvents(Instant from, int first, int max) {
    return read("/admin-events", from, first, max, this::toAdminEvent);
  }

  private <E> List<E> read(
      String path, Instant from, int first, int max, Function<JsonNode, E> convert) {
    UriComponentsBuilder uri =
        UriComponentsBuilder.fromUriString(adminRealmUrl + path)
            .queryParam("direction", "asc")
            .queryParam("first", first)
            .queryParam("max", max);
    if (from != null) {
      uri.queryParam("dateFrom", from.toEpochMilli());
    }
    String body;
    try {
      body =
          http.get()
              .uri(uri.build().toUri())
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + token())
              .accept(MediaType.APPLICATION_JSON)
              .retrieve()
              .body(String.class);
    } catch (RestClientResponseException e) {
      if (e.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
        forgetToken();
      }
      throw new IdentityProviderUnavailableException(
          "Keycloak answered " + e.getStatusCode() + " to " + path, e);
    } catch (ResourceAccessException e) {
      throw new IdentityProviderUnavailableException("Could not reach Keycloak at " + path, e);
    }
    try {
      List<E> events = new ArrayList<>();
      for (JsonNode node : json.readTree(body == null ? "[]" : body)) {
        events.add(convert.apply(node));
      }
      return events;
    } catch (JacksonException | IllegalArgumentException | NullPointerException e) {
      throw new IdentityProviderUnavailableException(
          "Keycloak answered events that could not be read from " + path, e);
    }
  }

  /** The access token of the service account, renewed shortly before it expires. */
  private synchronized String token() {
    Instant now = clock.instant();
    if (token != null && now.isBefore(tokenRenewAt)) {
      return token;
    }
    if (clientSecret == null || clientSecret.isBlank()) {
      throw new IdentityProviderUnavailableException(
          "KEYCLOAK_CLIENT_SECRET is not set: the events of Keycloak cannot be read", null);
    }
    MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
    form.add("grant_type", "client_credentials");
    form.add("client_id", clientId);
    form.add("client_secret", clientSecret);
    form.add("scope", ADMIN_API_SCOPE);
    JsonNode response;
    try {
      response =
          json.readTree(
              http.post()
                  .uri(tokenEndpoint)
                  .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                  .body(form)
                  .retrieve()
                  .body(String.class));
    } catch (RestClientResponseException e) {
      throw new IdentityProviderUnavailableException(
          "Keycloak refused the client credentials of " + clientId + " (" + e.getStatusCode() + ")",
          e);
    } catch (ResourceAccessException e) {
      throw new IdentityProviderUnavailableException("Could not reach Keycloak for a token", e);
    }
    String accessToken = text(response, "access_token");
    if (accessToken == null) {
      throw new IdentityProviderUnavailableException("Keycloak answered without a token", null);
    }
    long expiresIn = response.path("expires_in").asLong(0);
    token = accessToken;
    tokenRenewAt = now.plusSeconds(expiresIn).minus(TOKEN_MARGIN);
    return token;
  }

  private synchronized void forgetToken() {
    token = null;
  }

  private UserEvent toUserEvent(JsonNode node) {
    return new UserEvent(
        text(node, "id"),
        Instant.ofEpochMilli(node.path("time").asLong()),
        text(node, "type"),
        uuid(text(node, "userId")),
        text(node, "ipAddress"),
        text(node, "error"),
        text(node, "clientId"),
        strings(node.path("details")));
  }

  private AdminEvent toAdminEvent(JsonNode node) {
    JsonNode auth = node.path("authDetails");
    JsonNode representation = representation(text(node, "representation"));
    List<String> roleNames = new ArrayList<>();
    Boolean enabled = null;
    if (representation.isArray()) {
      for (JsonNode role : representation) {
        String name = text(role, "name");
        if (name != null) {
          roleNames.add(name);
        }
      }
    } else if (representation.path("enabled").isBoolean()) {
      enabled = representation.path("enabled").asBoolean();
    }
    return new AdminEvent(
        text(node, "id"),
        Instant.ofEpochMilli(node.path("time").asLong()),
        text(node, "operationType"),
        text(node, "resourceType"),
        text(node, "resourcePath"),
        roleNames,
        enabled,
        text(auth, "userId"),
        text(auth, "ipAddress"),
        strings(node.path("details")));
  }

  /** The representation sent with an admin event, which Keycloak keeps as a JSON string. */
  private JsonNode representation(String value) {
    if (value == null || value.isBlank()) {
      return MissingNode.getInstance();
    }
    try {
      return json.readTree(value);
    } catch (JacksonException e) {
      return MissingNode.getInstance();
    }
  }

  private static Map<String, String> strings(JsonNode object) {
    Map<String, String> values = new LinkedHashMap<>();
    if (object.isObject()) {
      for (Map.Entry<String, JsonNode> entry : object.properties()) {
        if (!entry.getValue().isNull()) {
          values.put(entry.getKey(), entry.getValue().asString());
        }
      }
    }
    return values;
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asString();
  }

  /** Keycloak user ids are UUIDs; a user of a federated store may have another kind of id. */
  private static UUID uuid(String value) {
    try {
      return value == null ? null : UUID.fromString(value);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }
}
