package br.pucrs.eventflow.iam;

import static br.pucrs.eventflow.iam.KeycloakTestRealm.formBody;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Accounts of the eventflow realm handled the way an operator would in the console: created and
 * given roles with the bootstrap admin of the master realm, and logged in with the password grant
 * of the confidential client {@code eventflow-iam} (test only; the SPA uses PKCE). Works with the
 * container of {@link KeycloakTestRealm#container()}.
 */
final class KeycloakTestAccounts {

  /** Secret of {@code eventflow-iam} in {@link KeycloakTestRealm#container()}. */
  static final String IAM_CLIENT_SECRET = "test-secret";

  private final String baseUrl;
  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();

  /** An account of the realm: its id (the {@code sub} of its tokens) and e-mail. */
  record Account(UUID id, String email) {}

  /** The Keycloak served at {@code baseUrl} (scheme, host and port). */
  KeycloakTestAccounts(String baseUrl) {
    this.baseUrl = baseUrl;
  }

  /** A new enabled account with {@link KeycloakTestRealm#PASSWORD}, with the default roles. */
  Account create(String firstName) throws Exception {
    String email = firstName.toLowerCase() + "-" + UUID.randomUUID() + "@example.com";
    return create(firstName, "Teste", email);
  }

  /** A new enabled account with the given names and e-mail (also its username). */
  Account create(String firstName, String lastName, String email) throws Exception {
    Map<String, Object> user = new LinkedHashMap<>();
    user.put("username", email);
    user.put("email", email);
    user.put("firstName", firstName);
    user.put("lastName", lastName);
    user.put("enabled", true);
    user.put("emailVerified", true);
    user.put(
        "credentials",
        List.of(
            Map.of("type", "password", "value", KeycloakTestRealm.PASSWORD, "temporary", false)));
    HttpResponse<String> created =
        admin("POST", "/admin/realms/eventflow/users", json.writeValueAsString(user));
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    String location = created.headers().firstValue("Location").orElseThrow();
    return new Account(UUID.fromString(location.substring(location.lastIndexOf('/') + 1)), email);
  }

  /** Gives a realm role to the account, as an Admin would in the console. */
  void grant(Account account, String role) throws Exception {
    HttpResponse<String> representation =
        admin("GET", "/admin/realms/eventflow/roles/" + role, null);
    assertThat(representation.statusCode()).isEqualTo(200);
    HttpResponse<String> mapped =
        admin(
            "POST",
            "/admin/realms/eventflow/users/" + account.id() + "/role-mappings/realm",
            "[" + representation.body() + "]");
    assertThat(mapped.statusCode()).isEqualTo(204);
  }

  /** The effective realm roles of the account in Keycloak, composites expanded. */
  List<String> realmRoles(Account account) throws Exception {
    HttpResponse<String> response =
        admin(
            "GET",
            "/admin/realms/eventflow/users/" + account.id() + "/role-mappings/realm/composite",
            null);
    assertThat(response.statusCode()).isEqualTo(200);
    List<String> roles = new ArrayList<>();
    json.readTree(response.body()).forEach(role -> roles.add(role.path("name").asString()));
    return roles;
  }

  /** A fresh access token of the account, issued now: it carries the roles it has now. */
  String accessToken(Account account) throws Exception {
    HttpResponse<String> response = passwordGrant(account);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return json.readTree(response.body()).path("access_token").asString();
  }

  /** The answer of the token endpoint to the password grant of the account, success or not. */
  HttpResponse<String> passwordGrant(Account account) throws Exception {
    Map<String, String> form = new LinkedHashMap<>();
    form.put("grant_type", "password");
    form.put("client_id", "eventflow-iam");
    form.put("client_secret", IAM_CLIENT_SECRET);
    form.put("scope", "openid");
    form.put("username", account.email());
    form.put("password", KeycloakTestRealm.PASSWORD);
    return post("/realms/eventflow/protocol/openid-connect/token", form);
  }

  /** The realm roles in the {@code realm_access.roles} claim of an access token. */
  List<String> tokenRoles(String accessToken) {
    JsonNode payload = json.readTree(Base64.getUrlDecoder().decode(accessToken.split("\\.")[1]));
    List<String> roles = new ArrayList<>();
    payload.path("realm_access").path("roles").forEach(role -> roles.add(role.asString()));
    return roles;
  }

  private HttpResponse<String> admin(String method, String path, String body) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(baseUrl + path))
            .header("Authorization", "Bearer " + masterToken())
            .method(
                method,
                body == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body));
    if (body != null) {
      request.header("Content-Type", "application/json");
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** Token of the bootstrap admin ({@code admin}/{@code admin}) of the master realm. */
  private String masterToken() throws Exception {
    Map<String, String> form = new LinkedHashMap<>();
    form.put("grant_type", "password");
    form.put("client_id", "admin-cli");
    form.put("username", "admin");
    form.put("password", "admin");
    HttpResponse<String> response = post("/realms/master/protocol/openid-connect/token", form);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return json.readTree(response.body()).path("access_token").asString();
  }

  private HttpResponse<String> post(String path, Map<String, String> form) throws Exception {
    return http.send(
        HttpRequest.newBuilder(URI.create(baseUrl + path))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(formBody(form)))
            .build(),
        HttpResponse.BodyHandlers.ofString());
  }
}
