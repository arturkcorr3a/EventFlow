package br.pucrs.eventflow.telemetria;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Integration tests for US-44: Prometheus scrape endpoint ({@code /actuator/prometheus}),
 * operational dashboard API for {@code OPERADOR} and {@code ADMIN}, RBAC isolation and Prometheus
 * query integration.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class PainelOperacionalIT {

  private static final String ISSUER = "http://localhost:8180/realms/eventflow";

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  private static RSAKey rsaKey;
  private static HttpServer jwksServer;
  private static HttpServer prometheusServer;
  private static ConfigurableApplicationContext context;
  private static int port;

  @BeforeAll
  static void startService() throws Exception {
    rsaKey = new RSAKeyGenerator(2048).keyID("test-key").generate();
    String jwksJson = new JWKSet(rsaKey.toPublicJWK()).toString();
    jwksServer = HttpServer.create(new InetSocketAddress(0), 0);
    jwksServer.createContext(
        "/certs",
        exchange -> {
          byte[] bytes = jwksJson.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    jwksServer.start();

    prometheusServer = startFakePrometheus();

    String jwksUri = "http://localhost:" + jwksServer.getAddress().getPort() + "/certs";
    String promUrl = "http://localhost:" + prometheusServer.getAddress().getPort();
    context =
        new SpringApplicationBuilder(TelemetriaApplication.class)
            .run(
                "--server.port=0",
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--KAFKA_BOOTSTRAP_SERVERS=" + KAFKA.getBootstrapServers(),
                "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                "--KEYCLOAK_JWK_SET_URI=" + jwksUri,
                "--PROMETHEUS_URL=" + promUrl);
    port = Integer.parseInt(context.getEnvironment().getProperty("local.server.port"));
  }

  @AfterAll
  static void stopService() {
    if (context != null) {
      context.close();
    }
    if (prometheusServer != null) {
      prometheusServer.stop(0);
    }
    if (jwksServer != null) {
      jwksServer.stop(0);
    }
  }

  @Test
  void actuatorPrometheusExposesHttpMetricsWithoutToken() throws Exception {
    // Trigger one HTTP request first so http_server_requests_seconds is recorded.
    HTTP.send(
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
            .GET()
            .build(),
        HttpResponse.BodyHandlers.ofString());

    HttpResponse<String> resp =
        HTTP.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/prometheus"))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString());

    assertThat(resp.statusCode()).isEqualTo(200);
    assertThat(resp.body()).contains("http_server_requests_seconds");
    assertThat(resp.body()).contains("application=\"telemetria\"");
  }

  @Test
  void operadorAndAdminReceiveLiveOperationalDashboardFromPrometheus() throws Exception {
    String operadorToken = token("op-1", List.of("OPERADOR"));
    String adminToken = token("adm-1", List.of("ADMIN"));

    HttpResponse<String> opResp =
        get("/api/telemetria/operador/painel?janelaMinutos=15", operadorToken);
    assertThat(opResp.statusCode()).isEqualTo(200);

    JsonNode body = JSON.readTree(opResp.body());
    assertThat(body.path("fonteDisponivel").asBoolean()).isTrue();
    assertThat(body.path("janelaMinutos").asInt()).isEqualTo(15);
    assertThat(body.path("vazaoReqPorSegundo").asDouble()).isEqualTo(2340.0);
    assertThat(body.path("latenciaP95Ms").asDouble()).isEqualTo(182.0);
    assertThat(body.path("taxaErrosPercentual").asDouble()).isEqualTo(0.4);
    assertThat(body.path("lagKafkaTotal").asLong()).isEqualTo(1920L);
    assertThat(body.path("outboxPendentes").asLong()).isEqualTo(38L);
    assertThat(body.path("mensagensDlq").asLong()).isEqualTo(3L);
    assertThat(body.path("servicos")).hasSize(5);
    assertThat(body.path("lags")).hasSize(1);
    assertThat(body.path("lags").get(0).path("topico").asText()).isEqualTo("checkout.pedidos");
    assertThat(body.path("lags").get(0).path("tendencia").asText()).isEqualTo("SUBINDO");

    HttpResponse<String> adminResp =
        get("/api/telemetria/admin/painel?janelaMinutos=30", adminToken);
    assertThat(adminResp.statusCode()).isEqualTo(200);
    assertThat(JSON.readTree(adminResp.body()).path("janelaMinutos").asInt()).isEqualTo(30);
  }

  @Test
  void enforcesRbacAndRejectsInvalidWindow() throws Exception {
    String clienteToken = token("cli-1", List.of("CLIENTE"));
    String operadorToken = token("op-1", List.of("OPERADOR"));
    String adminToken = token("adm-1", List.of("ADMIN"));

    assertThat(get("/api/telemetria/operador/painel", clienteToken).statusCode()).isEqualTo(403);
    assertThat(get("/api/telemetria/operador/painel", adminToken).statusCode()).isEqualTo(403);
    assertThat(get("/api/telemetria/admin/painel", operadorToken).statusCode()).isEqualTo(403);
    assertThat(get("/api/telemetria/operador/painel?janelaMinutos=99", operadorToken).statusCode())
        .isEqualTo(400);
  }

  private static HttpResponse<String> get(String path, String jwt) throws Exception {
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Authorization", "Bearer " + jwt)
            .GET()
            .build();
    return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static String token(String sub, List<String> roles) throws Exception {
    JWTClaimsSet claims =
        new JWTClaimsSet.Builder()
            .subject(sub)
            .issuer(ISSUER)
            .expirationTime(Date.from(Instant.now().plusSeconds(300)))
            .claim("realm_access", Map.of("roles", roles))
            .build();
    SignedJWT signed =
        new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-key").build(), claims);
    signed.sign(new RSASSASigner(rsaKey));
    return signed.serialize();
  }

  private static HttpServer startFakePrometheus() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext(
        "/api/v1/query",
        exchange -> {
          String rawQuery = exchange.getRequestURI().getRawQuery();
          String decoded =
              rawQuery == null ? "" : URLDecoder.decode(rawQuery, StandardCharsets.UTF_8);
          String json = fakeInstantQueryResponse(decoded);
          byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.createContext(
        "/api/v1/query_range",
        exchange -> {
          String json =
              "{\"status\":\"success\",\"data\":{\"resultType\":\"matrix\",\"result\":["
                  + "{\"metric\":{},\"values\":[[1733060000,\"1200\"],[1733060060,\"2340\"]]}]}}";
          byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.start();
    return server;
  }

  private static String fakeInstantQueryResponse(String query) {
    if (query.contains("max by (application) (up)")) {
      String body =
          """
          {"status":"success","data":{"resultType":"vector","result":[
            {"metric":{"application":"iam"},"value":[1733060000,"1"]},
            {"metric":{"application":"inventario"},"value":[1733060000,"1"]},
            {"metric":{"application":"checkout"},"value":[1733060000,"1"]},
            {"metric":{"application":"emissao"},"value":[1733060000,"1"]},
            {"metric":{"application":"telemetria"},"value":[1733060000,"1"]}
          ]}}
          """;
      return body;
    }
    if (query.contains("sum by (topic, consumergroup)") && query.contains("offset 1m")) {
      return "{\"status\":\"success\",\"data\":{\"resultType\":\"vector\",\"result\":["
          + "{\"metric\":{\"topic\":\"checkout.pedidos\",\"consumergroup\":\"emissao\"},"
          + "\"value\":[1733060000,\"1000\"]}]}}";
    }
    if (query.contains("sum by (topic, consumergroup)")) {
      return "{\"status\":\"success\",\"data\":{\"resultType\":\"vector\",\"result\":["
          + "{\"metric\":{\"topic\":\"checkout.pedidos\",\"consumergroup\":\"emissao\"},"
          + "\"value\":[1733060000,\"1840\"]}]}}";
    }
    if (query.contains("eventflow_outbox_pending")) {
      return scalarJson("38");
    }
    if (query.contains("kafka_topic_partition_current_offset")) {
      return scalarJson("3");
    }
    if (query.contains("kafka_consumergroup_lag")) {
      return scalarJson("1920");
    }
    if (query.contains("status=~\"5..\"")) {
      return scalarJson("0.4");
    }
    if (query.contains("histogram_quantile")) {
      return scalarJson("182");
    }
    return scalarJson("2340");
  }

  private static String scalarJson(String value) {
    return "{\"status\":\"success\",\"data\":{\"resultType\":\"vector\",\"result\":["
        + "{\"metric\":{},\"value\":[1733060000,\""
        + value
        + "\"]}]}}";
  }
}
