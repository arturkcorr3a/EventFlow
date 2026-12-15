package br.pucrs.eventflow.iam;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * The eventflow realm in a Keycloak container, driven over HTTP the way a browser does: login and
 * registration forms of the SPA's PKCE flow. Shared by KeycloakRealmIT and SessaoKeycloakIT.
 */
final class KeycloakTestRealm {

  static final String REALM_PATH = "/realms/eventflow";
  static final String CLIENT_ID = "eventflow-spa";
  static final String REDIRECT_URI = "http://localhost:5173/auth/callback";
  static final String PASSWORD = "Senha-forte-123";

  private static final Path REALM_FILE = Path.of("../../infra/keycloak/eventflow-realm.json");

  private final String baseUrl;

  /** The realm served at {@code baseUrl} (scheme, host and port of Keycloak). */
  KeycloakTestRealm(String baseUrl) {
    this.baseUrl = baseUrl;
  }

  /** Keycloak 26.8.2 in development mode, importing the realm file of the repository. */
  static GenericContainer<?> container() {
    return new GenericContainer<>(DockerImageName.parse("quay.io/keycloak/keycloak:26.8.2"))
        .withCommand("start-dev", "--import-realm")
        .withEnv("KC_BOOTSTRAP_ADMIN_USERNAME", "admin")
        .withEnv("KC_BOOTSTRAP_ADMIN_PASSWORD", "admin")
        .withEnv("KC_HEALTH_ENABLED", "true")
        // Resolves the ${KEYCLOAK_IAM_CLIENT_SECRET} placeholder of the realm file.
        .withEnv("KEYCLOAK_IAM_CLIENT_SECRET", "test-secret")
        .withCopyFileToContainer(
            MountableFile.forHostPath(REALM_FILE), "/opt/keycloak/data/import/eventflow-realm.json")
        .withExposedPorts(8080, 9000)
        .waitingFor(
            Wait.forHttp("/health/ready").forPort(9000).withStartupTimeout(Duration.ofMinutes(3)));
  }

  String baseUrl() {
    return baseUrl;
  }

  String authorizationEndpoint() {
    return baseUrl + REALM_PATH + "/protocol/openid-connect/auth";
  }

  String tokenEndpoint() {
    return baseUrl + REALM_PATH + "/protocol/openid-connect/token";
  }

  // --- Flows -------------------------------------------------------------------------------

  /** Opens the registration page (prompt=create) and submits it. */
  HttpResponse<String> register(Browser browser, Pkce pkce, String email) throws Exception {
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
  HttpResponse<String> login(Browser browser, Pkce pkce, String email, String password)
      throws Exception {
    HttpResponse<String> page = authorize(browser, pkce);
    assertThat(page.statusCode()).as("login page").isEqualTo(200);

    Map<String, String> form = new LinkedHashMap<>();
    form.put("username", email);
    form.put("password", password);
    form.put("credentialId", "");
    return browser.post(formAction(page.body(), "kc-form-login"), form);
  }

  /**
   * Starts an authorization request: the login page (200), or straight back to the SPA (302) when
   * the browser already has a session in Keycloak.
   */
  HttpResponse<String> authorize(Browser browser, Pkce pkce) throws Exception {
    return browser.get(authorizationEndpoint() + query(authorizationParams(pkce)));
  }

  /** A new account, registered through the form, with {@link #PASSWORD}. */
  String registeredUser() throws Exception {
    String email = newEmail();
    codeFrom(register(new Browser(), Pkce.create(), email));
    return email;
  }

  Map<String, String> authorizationParams(Pkce pkce) {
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
  static String codeFrom(HttpResponse<String> response) {
    assertThat(response.statusCode())
        .as("redirect back to the SPA, got: %s", response.body())
        .isEqualTo(302);
    String location = location(response);
    assertThat(location).startsWith(REDIRECT_URI);
    return queryParams(URI.create(location).getRawQuery()).get("code");
  }

  // --- HTML and HTTP helpers ---------------------------------------------------------------

  private static final Pattern FORM_TAG = Pattern.compile("<form\\b[^>]*>");
  private static final Pattern ACTION = Pattern.compile("\\baction=\"([^\"]+)\"");

  /** The action URL of the form with the given id. */
  static String formAction(String html, String formId) {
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

  /** Whether the page has the form with the given id. */
  static boolean hasForm(String html, String formId) {
    Matcher forms = FORM_TAG.matcher(html);
    while (forms.find()) {
      if (forms.group().contains("id=\"" + formId + "\"")) {
        return true;
      }
    }
    return false;
  }

  /** The text of the error shown next to the login fields. */
  static String errorMessage(String html) {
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

  static String location(HttpResponse<String> response) {
    return response.headers().firstValue("Location").orElse("");
  }

  static String newEmail() {
    return "cliente-" + UUID.randomUUID() + "@example.com";
  }

  static String query(Map<String, String> params) {
    return "?" + formBody(params);
  }

  static String formBody(Map<String, String> fields) {
    return fields.entrySet().stream()
        .map(
            field ->
                URLEncoder.encode(field.getKey(), StandardCharsets.UTF_8)
                    + "="
                    + URLEncoder.encode(field.getValue(), StandardCharsets.UTF_8))
        .collect(Collectors.joining("&"));
  }

  static Map<String, String> queryParams(String rawQuery) {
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
  static final class Browser {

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
  record Pkce(String verifier, String challenge) {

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
