package br.pucrs.eventflow.iam;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The Admin API of the Keycloak of the tests, called as the bootstrap admin of the master realm: it
 * prepares accounts and makes the administrative changes the audit trail must record (US-17).
 */
final class KeycloakAdminTestClient {

  private final String baseUrl;
  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();

  /**
   * The Keycloak served at {@code baseUrl}, with the {@code admin}/{@code admin} bootstrap user.
   */
  KeycloakAdminTestClient(String baseUrl) {
    this.baseUrl = baseUrl;
  }

  /** Creates an enabled account whose username is the e-mail; returns its id. */
  String createUser(String email, String password, String... requiredActions) throws Exception {
    Map<String, Object> user = new LinkedHashMap<>();
    user.put("username", email);
    user.put("email", email);
    user.put("firstName", "Ana");
    user.put("lastName", "Souza");
    user.put("enabled", true);
    user.put("emailVerified", true);
    user.put("requiredActions", List.of(requiredActions));
    user.put(
        "credentials", List.of(Map.of("type", "password", "value", password, "temporary", false)));
    HttpResponse<String> created = send("POST", "/users", json.writeValueAsString(user));
    assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
    String location = created.headers().firstValue("Location").orElseThrow();
    return location.substring(location.lastIndexOf('/') + 1);
  }

  void assignRealmRole(String userId, String role) throws Exception {
    expectNoContent(send("POST", roleMappings(userId), "[" + realmRole(role) + "]"));
  }

  void removeRealmRole(String userId, String role) throws Exception {
    expectNoContent(send("DELETE", roleMappings(userId), "[" + realmRole(role) + "]"));
  }

  void setEnabled(String userId, boolean enabled) throws Exception {
    expectNoContent(send("PUT", "/users/" + userId, "{\"enabled\":" + enabled + "}"));
  }

  void resetPassword(String userId, String password) throws Exception {
    expectNoContent(
        send(
            "PUT",
            "/users/" + userId + "/reset-password",
            json.writeValueAsString(
                Map.of("type", "password", "value", password, "temporary", false))));
  }

  /** Changes attributes of the eventflow realm, such as the brute force limits. */
  void updateRealm(Map<String, Object> attributes) throws Exception {
    expectNoContent(send("PUT", "", json.writeValueAsString(attributes)));
  }

  private String realmRole(String role) throws Exception {
    HttpResponse<String> response = send("GET", "/roles/" + role, null);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return response.body();
  }

  private static String roleMappings(String userId) {
    return "/users/" + userId + "/role-mappings/realm";
  }

  private static void expectNoContent(HttpResponse<String> response) {
    assertThat(response.statusCode()).as(response.body()).isEqualTo(204);
  }

  private HttpResponse<String> send(String method, String path, String body) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(baseUrl + "/admin/realms/eventflow" + path))
            .header("Authorization", "Bearer " + token())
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

  private String token() throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(baseUrl + "/realms/master/protocol/openid-connect/token"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(
                HttpRequest.BodyPublishers.ofString(
                    KeycloakTestRealm.formBody(
                        Map.of(
                            "grant_type", "password",
                            "client_id", "admin-cli",
                            "username", "admin",
                            "password", "admin"))))
            .build();
    JsonNode response =
        json.readTree(http.send(request, HttpResponse.BodyHandlers.ofString()).body());
    return response.path("access_token").asString();
  }
}
