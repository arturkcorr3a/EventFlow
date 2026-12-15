package br.pucrs.eventflow.iam;

import static br.pucrs.eventflow.iam.KeycloakTestRealm.CLIENT_ID;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.PASSWORD;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.REALM_PATH;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.REDIRECT_URI;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.codeFrom;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.errorMessage;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.location;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.newEmail;
import static br.pucrs.eventflow.iam.KeycloakTestRealm.query;
import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.iam.KeycloakTestRealm.Browser;
import br.pucrs.eventflow.iam.KeycloakTestRealm.Pkce;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the autenticacao spec that the identity provider answers: the eventflow realm
 * (infra/keycloak/eventflow-realm.json) running in a real Keycloak.
 *
 * <p>The test drives the Keycloak pages over HTTP like a browser without JavaScript: it submits the
 * forms, keeps the cookies and stops at the redirect back to the SPA to read the code. Each flow
 * uses a new cookie jar, so no SSO session leaks from one flow to another, and each scenario uses
 * its own e-mail, so the brute force protection of one does not affect another.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class KeycloakRealmIT {

  private static final List<String> STAFF_ROLES = List.of("ORGANIZADOR", "OPERADOR", "ADMIN");

  @Container static final GenericContainer<?> KEYCLOAK = KeycloakTestRealm.container();

  private static KeycloakTestRealm realm;

  private final JsonMapper json = JsonMapper.builder().build();

  @BeforeAll
  static void realm() {
    realm =
        new KeycloakTestRealm("http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080));
  }

  @Test
  void selfRegistrationCreatesClienteWithoutStaffRoles() throws Exception {
    String email = newEmail();
    Pkce pkce = Pkce.create();

    HttpResponse<String> response = realm.register(new Browser(), pkce, email);

    JsonNode accessToken = payload(exchange(codeFrom(response), pkce.verifier()));
    assertThat(roles(accessToken)).contains("CLIENTE").doesNotContainAnyElementsOf(STAFF_ROLES);
    assertThat(accessToken.path("email").asString()).isEqualTo(email);
    assertThat(accessToken.path("name").asString()).isEqualTo("Ana Souza");
    assertThat(usersWithEmail(email)).isEqualTo(1);
  }

  @Test
  void registrationWithExistingEmailIsRejected() throws Exception {
    String email = newEmail();
    codeFrom(realm.register(new Browser(), Pkce.create(), email));

    HttpResponse<String> second = realm.register(new Browser(), Pkce.create(), email);

    assertThat(second.statusCode()).isEqualTo(200);
    assertThat(usersWithEmail(email)).isEqualTo(1);
  }

  @Test
  void loginWithPkceReturnsSignedJwt() throws Exception {
    String email = realm.registeredUser();
    Pkce pkce = Pkce.create();

    HttpResponse<String> response = realm.login(new Browser(), pkce, email, PASSWORD);

    String accessToken = exchange(codeFrom(response), pkce.verifier());
    JsonNode header = part(accessToken, 0);
    JsonNode payload = part(accessToken, 1);
    assertThat(header.path("alg").asString()).isEqualTo("RS256");
    assertThat(signatureIsValid(accessToken, header.path("kid").asString())).isTrue();
    assertThat(payload.path("iss").asString()).isEqualTo(realm.baseUrl() + REALM_PATH);
    assertThat(payload.path("sub").asString()).isNotBlank();
    assertThat(roles(payload)).contains("CLIENTE");
  }

  @Test
  void codeIsNotRedeemedWithAnotherVerifier() throws Exception {
    String email = realm.registeredUser();
    Pkce pkce = Pkce.create();
    String code = codeFrom(realm.login(new Browser(), pkce, email, PASSWORD));

    HttpResponse<String> response = tokenRequest(code, Pkce.create().verifier());

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(json.readTree(response.body()).path("error").asString()).isEqualTo("invalid_grant");
  }

  @Test
  void authorizationWithoutCodeChallengeIsRejected() throws Exception {
    Map<String, String> params = realm.authorizationParams(Pkce.create());
    params.remove("code_challenge");
    params.remove("code_challenge_method");

    HttpResponse<String> response =
        new Browser().get(realm.authorizationEndpoint() + query(params));

    assertThat(response.statusCode()).isEqualTo(302);
    assertThat(location(response)).startsWith(REDIRECT_URI).contains("error=invalid_request");
  }

  @Test
  void unknownEmailAndWrongPasswordShowTheSameMessage() throws Exception {
    String email = realm.registeredUser();

    HttpResponse<String> unknownEmail =
        realm.login(new Browser(), Pkce.create(), newEmail(), PASSWORD);
    HttpResponse<String> wrongPassword =
        realm.login(new Browser(), Pkce.create(), email, "senha-errada");

    assertThat(unknownEmail.statusCode()).isEqualTo(200);
    assertThat(wrongPassword.statusCode()).isEqualTo(200);
    assertThat(errorMessage(unknownEmail.body())).isNotBlank();
    assertThat(errorMessage(wrongPassword.body())).isEqualTo(errorMessage(unknownEmail.body()));
  }

  @Test
  void accountLockedByBruteForceShowsTheSameMessage() throws Exception {
    String email = realm.registeredUser();
    String invalidCredentials =
        errorMessage(realm.login(new Browser(), Pkce.create(), newEmail(), PASSWORD).body());
    // Failures in quick succession trigger the temporary lockout of the realm.
    for (int attempt = 0; attempt < 3; attempt++) {
      realm.login(new Browser(), Pkce.create(), email, "senha-errada");
    }

    HttpResponse<String> locked = realm.login(new Browser(), Pkce.create(), email, PASSWORD);

    assertThat(locked.statusCode()).isEqualTo(200);
    assertThat(errorMessage(locked.body())).isEqualTo(invalidCredentials);
  }

  // --- Token endpoint and admin API --------------------------------------------------------

  /** Exchanges the code for tokens and returns the access token. */
  private String exchange(String code, String verifier) throws Exception {
    HttpResponse<String> response = tokenRequest(code, verifier);
    assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
    return json.readTree(response.body()).path("access_token").asString();
  }

  private HttpResponse<String> tokenRequest(String code, String verifier) throws Exception {
    Map<String, String> form = new LinkedHashMap<>();
    form.put("grant_type", "authorization_code");
    form.put("client_id", CLIENT_ID);
    form.put("redirect_uri", REDIRECT_URI);
    form.put("code", code);
    form.put("code_verifier", verifier);
    return new Browser().post(realm.tokenEndpoint(), form);
  }

  private int usersWithEmail(String email) throws Exception {
    Map<String, String> form = new LinkedHashMap<>();
    form.put("grant_type", "password");
    form.put("client_id", "admin-cli");
    form.put("username", "admin");
    form.put("password", "admin");
    String adminToken =
        json.readTree(
                new Browser()
                    .post(realm.baseUrl() + "/realms/master/protocol/openid-connect/token", form)
                    .body())
            .path("access_token")
            .asString();

    String url =
        realm.baseUrl()
            + "/admin"
            + REALM_PATH
            + "/users"
            + query(Map.of("email", email, "exact", "true"));
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(url))
            .header("Authorization", "Bearer " + adminToken)
            .build();
    HttpResponse<String> response =
        HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    return json.readTree(response.body()).size();
  }

  // --- JWT ---------------------------------------------------------------------------------

  private JsonNode payload(String jwt) {
    return part(jwt, 1);
  }

  private JsonNode part(String jwt, int index) {
    return json.readTree(Base64.getUrlDecoder().decode(jwt.split("\\.")[index]));
  }

  private static List<String> roles(JsonNode payload) {
    List<String> roles = new ArrayList<>();
    payload.path("realm_access").path("roles").forEach(role -> roles.add(role.asString()));
    return roles;
  }

  /** Verifies the RS256 signature with the realm public key published in its JWKS. */
  private boolean signatureIsValid(String jwt, String keyId) throws Exception {
    HttpResponse<String> jwks =
        new Browser().get(realm.baseUrl() + REALM_PATH + "/protocol/openid-connect/certs");
    JsonNode key = null;
    for (JsonNode candidate : json.readTree(jwks.body()).path("keys")) {
      if (keyId.equals(candidate.path("kid").asString())) {
        key = candidate;
      }
    }
    assertThat(key).as("key %s in the JWKS", keyId).isNotNull();

    Base64.Decoder decoder = Base64.getUrlDecoder();
    PublicKey publicKey =
        KeyFactory.getInstance("RSA")
            .generatePublic(
                new RSAPublicKeySpec(
                    new BigInteger(1, decoder.decode(key.path("n").asString())),
                    new BigInteger(1, decoder.decode(key.path("e").asString()))));
    int lastDot = jwt.lastIndexOf('.');
    Signature signature = Signature.getInstance("SHA256withRSA");
    signature.initVerify(publicKey);
    signature.update(jwt.substring(0, lastDot).getBytes(StandardCharsets.US_ASCII));
    return signature.verify(decoder.decode(jwt.substring(lastDot + 1)));
  }
}
