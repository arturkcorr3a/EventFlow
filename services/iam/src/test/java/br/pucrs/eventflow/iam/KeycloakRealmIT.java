package br.pucrs.eventflow.iam;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigInteger;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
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

  private static final Path REALM_FILE = Path.of("../../infra/keycloak/eventflow-realm.json");
  private static final String REALM_PATH = "/realms/eventflow";
  private static final String CLIENT_ID = "eventflow-spa";
  private static final String REDIRECT_URI = "http://localhost:5173/auth/callback";
  private static final String PASSWORD = "Senha-forte-123";
  private static final List<String> STAFF_ROLES = List.of("ORGANIZADOR", "OPERADOR", "ADMIN");

  @Container
  static final GenericContainer<?> KEYCLOAK =
      new GenericContainer<>(DockerImageName.parse("quay.io/keycloak/keycloak:26.8.2"))
          .withCommand("start-dev", "--import-realm")
          .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
          .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
          .withEnv("KC_HEALTH_ENABLED", "true")
          // Resolves the ${KEYCLOAK_IAM_CLIENT_SECRET} placeholder of the realm file.
          .withEnv("KEYCLOAK_IAM_CLIENT_SECRET", "test-secret")
          .withCopyFileToContainer(
              MountableFile.forHostPath(REALM_FILE),
              "/opt/keycloak/data/import/eventflow-realm.json")
          .withExposedPorts(8080, 9000)
          .waitingFor(
              Wait.forHttp("/health/ready")
                  .forPort(9000)
                  .withStartupTimeout(Duration.ofMinutes(3)));

  private final JsonMapper json = JsonMapper.builder().build();

  @Test
  void selfRegistrationCreatesClienteWithoutStaffRoles() throws Exception {
    String email = newEmail();
    Pkce pkce = Pkce.create();

    HttpResponse<String> response = register(new Browser(), pkce, email);

    JsonNode accessToken = payload(exchange(codeFrom(response), pkce.verifier()));
    assertThat(roles(accessToken)).contains("CLIENTE").doesNotContainAnyElementsOf(STAFF_ROLES);
    assertThat(accessToken.path("email").asString()).isEqualTo(email);
    assertThat(accessToken.path("name").asString()).isEqualTo("Ana Souza");
    assertThat(usersWithEmail(email)).isEqualTo(1);
  }

  @Test
  void registrationWithExistingEmailIsRejected() throws Exception {
    String email = newEmail();
    codeFrom(register(new Browser(), Pkce.create(), email));

    HttpResponse<String> second = register(new Browser(), Pkce.create(), email);

    assertThat(second.statusCode()).isEqualTo(200);
    assertThat(usersWithEmail(email)).isEqualTo(1);
  }

  @Test
  void loginWithPkceReturnsSignedJwt() throws Exception {
    String email = registeredUser();
    Pkce pkce = Pkce.create();

    HttpResponse<String> response = login(new Browser(), pkce, email, PASSWORD);

    String accessToken = exchange(codeFrom(response), pkce.verifier());
    JsonNode header = part(accessToken, 0);
    JsonNode payload = part(accessToken, 1);
    assertThat(header.path("alg").asString()).isEqualTo("RS256");
    assertThat(signatureIsValid(accessToken, header.path("kid").asString())).isTrue();
    assertThat(payload.path("iss").asString()).isEqualTo(baseUrl() + REALM_PATH);
    assertThat(payload.path("sub").asString()).isNotBlank();
    assertThat(roles(payload)).contains("CLIENTE");
  }

  @Test
  void codeIsNotRedeemedWithAnotherVerifier() throws Exception {
    String email = registeredUser();
    Pkce pkce = Pkce.create();
    String code = codeFrom(login(new Browser(), pkce, email, PASSWORD));

    HttpResponse<String> response = tokenRequest(code, Pkce.create().verifier());

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(json.readTree(response.body()).path("error").asString()).isEqualTo("invalid_grant");
  }

  @Test
  void authorizationWithoutCodeChallengeIsRejected() throws Exception {
    Map<String, String> params = authorizationParams(Pkce.create());
    params.remove("code_challenge");
    params.remove("code_challenge_method");

    HttpResponse<String> response = new Browser().get(authorizationEndpoint() + query(params));

    assertThat(response.statusCode()).isEqualTo(302);
    assertThat(location(response)).startsWith(REDIRECT_URI).contains("error=invalid_request");
  }

  @Test
  void unknownEmailAndWrongPasswordShowTheSameMessage() throws Exception {
    String email = registeredUser();

    HttpResponse<String> unknownEmail = login(new Browser(), Pkce.create(), newEmail(), PASSWORD);
    HttpResponse<String> wrongPassword = login(new Browser(), Pkce.create(), email, "senha-errada");

    assertThat(unknownEmail.statusCode()).isEqualTo(200);
    assertThat(wrongPassword.statusCode()).isEqualTo(200);
    assertThat(errorMessage(unknownEmail.body())).isNotBlank();
    assertThat(errorMessage(wrongPassword.body())).isEqualTo(errorMessage(unknownEmail.body()));
  }

  @Test
  void accountLockedByBruteForceShowsTheSameMessage() throws Exception {
    String email = registeredUser();
    String invalidCredentials =
        errorMessage(login(new Browser(), Pkce.create(), newEmail(), PASSWORD).body());
    // Failures in quick succession trigger the temporary lockout of the realm.
    for (int attempt = 0; attempt < 3; attempt++) {
      login(new Browser(), Pkce.create(), email, "senha-errada");
    }

    HttpResponse<String> locked = login(new Browser(), Pkce.create(), email, PASSWORD);

    assertThat(locked.statusCode()).isEqualTo(200);
    assertThat(errorMessage(locked.body())).isEqualTo(invalidCredentials);
  }

  // --- Flows -------------------------------------------------------------------------------

  /** Opens the registration page (prompt=create) and submits it. */
  private HttpResponse<String> register(Browser browser, Pkce pkce, String email) throws Exception {
    Map<String, String> params = authorizationParams(pkce);
    params.put("prompt", "create");
    HttpResponse<String> page = browser.get(authorizationEndpoint() + query(params));
    assertThat(page.statusCode()).as("registration page").isEqualTo(200);

    Map<String, String> form = new LinkedHashMap<>();
    form.put("firstName", "Ana");
    form.put("lastName", "Souza");
    form.put("email", email);
    form.put("password", PASSWORD);
    form.put("password-confirm", PASSWORD);
    return browser.post(formAction(page.body(), "kc-register-form"), form);
  }

  /** Opens the login page and submits the credentials. */
  private HttpResponse<String> login(Browser browser, Pkce pkce, String email, String password)
      throws Exception {
    HttpResponse<String> page =
        browser.get(authorizationEndpoint() + query(authorizationParams(pkce)));
    assertThat(page.statusCode()).as("login page").isEqualTo(200);

    Map<String, String> form = new LinkedHashMap<>();
    form.put("username", email);
    form.put("password", password);
    form.put("credentialId", "");
    return browser.post(formAction(page.body(), "kc-form-login"), form);
  }

  private String registeredUser() throws Exception {
    String email = newEmail();
    codeFrom(register(new Browser(), Pkce.create(), email));
    return email;
  }

  private Map<String, String> authorizationParams(Pkce pkce) {
    Map<String, String> params = new LinkedHashMap<>();
    params.put("client_id", CLIENT_ID);
    params.put("response_type", "code");
    params.put("redirect_uri", REDIRECT_URI);
    params.put("scope", "openid profile email");
    params.put("state", UUID.randomUUID().toString());
    params.put("code_challenge", pkce.challenge());
    params.put("code_challenge_method", "S256");
    return params;
  }

  /** Reads the authorization code from the redirect back to the SPA. */
  private static String codeFrom(HttpResponse<String> response) {
    assertThat(response.statusCode())
        .as("redirect back to the SPA, got: %s", response.body())
        .isEqualTo(302);
    String location = location(response);
    assertThat(location).startsWith(REDIRECT_URI);
    return queryParams(URI.create(location).getRawQuery()).get("code");
  }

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
    return new Browser().post(baseUrl() + REALM_PATH + "/protocol/openid-connect/token", form);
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
                    .post(baseUrl() + "/realms/master/protocol/openid-connect/token", form)
                    .body())
            .path("access_token")
            .asString();

    String url =
        baseUrl()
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
        new Browser().get(baseUrl() + REALM_PATH + "/protocol/openid-connect/certs");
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

  // --- HTML and HTTP helpers ---------------------------------------------------------------

  private static final Pattern FORM_TAG = Pattern.compile("<form\\b[^>]*>");
  private static final Pattern ACTION = Pattern.compile("\\baction=\"([^\"]+)\"");

  /** The action URL of the form with the given id. */
  private static String formAction(String html, String formId) {
    Matcher forms = FORM_TAG.matcher(html);
    while (forms.find()) {
      String tag = forms.group();
      Matcher action = ACTION.matcher(tag);
      if (tag.contains("id=\"" + formId + "\"") && action.find()) {
        return unescapeHtml(action.group(1));
      }
    }
    throw new AssertionError("Form " + formId + " not found in:\n" + html);
  }

  /** The text of the error shown next to the login fields. */
  private static String errorMessage(String html) {
    Matcher error =
        Pattern.compile("class=\"[^\"]*kc-feedback-text[^\"]*\"[^>]*>\\s*([^<]+?)\\s*<")
            .matcher(html);
    if (!error.find() || error.group(1).isBlank()) {
      throw new AssertionError("No error message in:\n" + html);
    }
    return unescapeHtml(error.group(1));
  }

  private static String unescapeHtml(String text) {
    return text.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'");
  }

  private static String location(HttpResponse<String> response) {
    return response.headers().firstValue("Location").orElse("");
  }

  private static String authorizationEndpoint() {
    return baseUrl() + REALM_PATH + "/protocol/openid-connect/auth";
  }

  private static String baseUrl() {
    return "http://" + KEYCLOAK.getHost() + ":" + KEYCLOAK.getMappedPort(8080);
  }

  private static String newEmail() {
    return "cliente-" + UUID.randomUUID() + "@example.com";
  }

  private static String query(Map<String, String> params) {
    return "?" + formBody(params);
  }

  private static String formBody(Map<String, String> fields) {
    return fields.entrySet().stream()
        .map(
            field ->
                URLEncoder.encode(field.getKey(), StandardCharsets.UTF_8)
                    + "="
                    + URLEncoder.encode(field.getValue(), StandardCharsets.UTF_8))
        .collect(Collectors.joining("&"));
  }

  private static Map<String, String> queryParams(String rawQuery) {
    Map<String, String> params = new LinkedHashMap<>();
    for (String pair : rawQuery.split("&")) {
      String[] keyValue = pair.split("=", 2);
      params.put(
          URLDecoder.decode(keyValue[0], StandardCharsets.UTF_8),
          keyValue.length > 1 ? URLDecoder.decode(keyValue[1], StandardCharsets.UTF_8) : "");
    }
    return params;
  }

  /**
   * One browser session: its own cookies, and redirects are not followed.
   *
   * <p>Keycloak treats http://localhost as a secure context and marks its cookies Secure. Browsers
   * send them back to localhost, but java.net.CookieManager does not over plain HTTP, so this jar
   * keeps every cookie by name and sends them all.
   */
  private static final class Browser {

    private final HttpClient http =
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final Map<String, String> cookies = new LinkedHashMap<>();

    HttpResponse<String> get(String url) throws Exception {
      return send(HttpRequest.newBuilder(URI.create(url)));
    }

    HttpResponse<String> post(String url, Map<String, String> form) throws Exception {
      return send(
          HttpRequest.newBuilder(URI.create(url))
              .header("Content-Type", "application/x-www-form-urlencoded")
              .POST(HttpRequest.BodyPublishers.ofString(formBody(form))));
    }

    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
      if (!cookies.isEmpty()) {
        request.header(
            "Cookie",
            cookies.entrySet().stream()
                .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
                .collect(Collectors.joining("; ")));
      }
      HttpResponse<String> response =
          http.send(request.build(), HttpResponse.BodyHandlers.ofString());
      for (String header : response.headers().allValues("Set-Cookie")) {
        String[] nameValue = header.split(";", 2)[0].split("=", 2);
        String value = nameValue.length > 1 ? nameValue[1] : "";
        if (value.isEmpty() || header.toLowerCase().contains("max-age=0")) {
          cookies.remove(nameValue[0]);
        } else {
          cookies.put(nameValue[0], value);
        }
      }
      return response;
    }
  }

  /** PKCE pair with the S256 method (RFC 7636). */
  private record Pkce(String verifier, String challenge) {

    static Pkce create() throws Exception {
      byte[] random = new byte[32];
      new SecureRandom().nextBytes(random);
      String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
      byte[] hash =
          MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
      return new Pkce(verifier, Base64.getUrlEncoder().withoutPadding().encodeToString(hash));
    }
  }
}
