package br.pucrs.eventflow.iam.keycloak;

import br.pucrs.eventflow.iam.application.IdentityEventSource;
import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.domain.AdminEvent;
import br.pucrs.eventflow.iam.domain.UserEvent;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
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
 * <p>The token of the service account comes from {@link KeycloakAdminToken}, shared with the other
 * adapters of the Admin API (design D7 of US-16); a token the Admin API refuses is forgotten.
 */
@Component
class KeycloakEventSource implements IdentityEventSource {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

  private final RestClient http;
  private final JsonMapper json;
  private final KeycloakAdminToken token;

  @Autowired
  KeycloakEventSource(JsonMapper json, KeycloakAdminToken token) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    requests.setReadTimeout(READ_TIMEOUT);
    this.http = RestClient.builder().requestFactory(requests).build();
    this.json = json;
    this.token = token;
  }

  /** An event source with a token of its own, for the tests of this class. */
  KeycloakEventSource(
      JsonMapper json,
      Clock clock,
      String keycloakUrl,
      String issuerUri,
      String clientId,
      String clientSecret) {
    this(json, new KeycloakAdminToken(clock, keycloakUrl, issuerUri, clientId, clientSecret));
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
        UriComponentsBuilder.fromUriString(token.adminRealmUrl() + path)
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
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + token.get())
              .accept(MediaType.APPLICATION_JSON)
              .retrieve()
              .body(String.class);
    } catch (RestClientResponseException e) {
      if (e.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
        token.forget();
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
