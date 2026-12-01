package br.pucrs.eventflow.iam.keycloak;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.UserDirectory;
import br.pucrs.eventflow.iam.domain.ContaUsuario;
import br.pucrs.eventflow.iam.domain.Papel;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Accounts of the Keycloak realm, searched, enabled and disabled through the Admin API as the
 * service account of {@code eventflow-iam} (design D2, D4 and D7 of US-16).
 *
 * <p>Keycloak splits the search text into words and requires each one to match the username, first
 * name, last name or e-mail; a word matches by prefix unless it is wrapped in {@code *}. Each word
 * of the Admin's text is therefore wrapped, so that it matches anywhere. The list of users carries
 * no roles, so the effective realm roles of each account are read one by one.
 */
@Component
class KeycloakUserDirectory implements UserDirectory {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);
  private static final ParameterizedTypeReference<List<UserRepresentation>> USERS =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<RoleRepresentation>> ROLES =
      new ParameterizedTypeReference<>() {};

  private final RestClient http;
  private final KeycloakAdminToken token;

  KeycloakUserDirectory(KeycloakAdminToken token) {
    JdkClientHttpRequestFactory requests =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    requests.setReadTimeout(READ_TIMEOUT);
    this.http = RestClient.builder().requestFactory(requests).build();
    this.token = token;
  }

  @Override
  public List<ContaUsuario> search(String busca, int first, int max) {
    URI uri =
        users("/users", busca)
            .queryParam("briefRepresentation", true)
            .queryParam("first", first)
            .queryParam("max", max)
            .encode()
            .buildAndExpand(searchVariables(busca))
            .toUri();
    List<UserRepresentation> users =
        call("search of users", () -> get(uri).body(USERS), List.<UserRepresentation>of());
    return users.stream().map(this::toConta).toList();
  }

  @Override
  public long count(String busca) {
    URI uri = users("/users/count", busca).encode().buildAndExpand(searchVariables(busca)).toUri();
    Long count = call("count of users", () -> get(uri).body(Long.class), 0L);
    return count == null ? 0 : count;
  }

  @Override
  public Optional<ContaUsuario> find(UUID id) {
    URI uri = adminUri("/users/{id}", id);
    try {
      UserRepresentation user =
          call("user " + id, () -> get(uri).body(UserRepresentation.class), null);
      return Optional.ofNullable(user).map(this::toConta);
    } catch (NotFound e) {
      return Optional.empty();
    }
  }

  @Override
  public void setEnabled(UUID id, boolean enabled) {
    URI uri = adminUri("/users/{id}", id);
    call(
        (enabled ? "enabling" : "disabling") + " of user " + id,
        () ->
            http.put()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("enabled", enabled))
                .retrieve()
                .toBodilessEntity(),
        null);
  }

  @Override
  public void logout(UUID id) {
    URI uri = adminUri("/users/{id}/logout", id);
    call(
        "logout of user " + id,
        () ->
            http.post()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, bearer())
                .retrieve()
                .toBodilessEntity(),
        null);
  }

  /**
   * The search text Keycloak gets for the Admin's text: each word wrapped in {@code *}, without the
   * {@code *} and {@code "} the Admin typed (which Keycloak reads as syntax); null when no word is
   * left.
   */
  static String searchText(String busca) {
    if (busca == null) {
      return null;
    }
    String text =
        Arrays.stream(busca.strip().split("\\s+"))
            .map(word -> word.replace("*", "").replace("\"", ""))
            .filter(word -> !word.isEmpty())
            .map(word -> "*" + word + "*")
            .collect(Collectors.joining(" "));
    return text.isEmpty() ? null : text;
  }

  private ContaUsuario toConta(UserRepresentation user) {
    UUID id = UUID.fromString(user.id());
    URI uri = adminUri("/users/{id}/role-mappings/realm/composite", id);
    List<RoleRepresentation> roles =
        call("roles of user " + id, () -> get(uri).body(ROLES), List.<RoleRepresentation>of());
    List<Papel> papeis =
        Papel.fromTokenRoles(
            roles == null ? List.of() : roles.stream().map(RoleRepresentation::name).toList());
    return ContaUsuario.of(
        id,
        user.username(),
        user.firstName(),
        user.lastName(),
        user.email(),
        !Boolean.FALSE.equals(user.enabled()),
        papeis);
  }

  private UriComponentsBuilder users(String path, String busca) {
    UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(token.adminRealmUrl() + path);
    if (searchText(busca) != null) {
      uri.queryParam("search", "{search}");
    }
    return uri;
  }

  private static Map<String, Object> searchVariables(String busca) {
    Map<String, Object> variables = new HashMap<>();
    variables.put("search", searchText(busca));
    return variables;
  }

  private URI adminUri(String path, UUID id) {
    return UriComponentsBuilder.fromUriString(token.adminRealmUrl() + path)
        .buildAndExpand(id)
        .toUri();
  }

  private RestClient.ResponseSpec get(URI uri) {
    return http.get()
        .uri(uri)
        .header(HttpHeaders.AUTHORIZATION, bearer())
        .accept(MediaType.APPLICATION_JSON)
        .retrieve();
  }

  private String bearer() {
    return "Bearer " + token.get();
  }

  /**
   * Any refusal or failure of Keycloak means the accounts cannot be read or changed now; a 404 is
   * thrown as {@link NotFound}, which only {@link #find} expects. A token refused with 401 is
   * forgotten.
   */
  private <T> T call(String what, Supplier<T> request, T whenEmpty) {
    T result;
    try {
      result = request.get();
    } catch (RestClientResponseException e) {
      if (e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
        throw new NotFound();
      }
      if (e.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)) {
        token.forget();
      }
      throw new IdentityProviderUnavailableException(
          "Keycloak answered " + e.getStatusCode() + " to the " + what, e);
    } catch (ResourceAccessException e) {
      throw new IdentityProviderUnavailableException("Could not reach Keycloak for the " + what, e);
    } catch (RestClientException e) {
      throw new IdentityProviderUnavailableException(
          "Keycloak answered something unreadable to the " + what, e);
    }
    return result == null ? whenEmpty : result;
  }

  /** Keycloak answered 404: the account does not exist. */
  private static final class NotFound extends IdentityProviderUnavailableException {

    private static final long serialVersionUID = 1L;

    NotFound() {
      super("Keycloak answered 404", null);
    }
  }

  /** The fields of a user of the Admin API that the IAM reads. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record UserRepresentation(
      String id,
      String username,
      String firstName,
      String lastName,
      String email,
      Boolean enabled) {}

  /** The field of a role of the Admin API that the IAM reads. */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record RoleRepresentation(String name) {}
}
