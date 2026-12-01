package br.pucrs.eventflow.iam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the servico-base spec that need a real PostgreSQL.
 *
 * <p>Each test uses a new database inside the same container, so that the Flyway history of one
 * scenario does not affect another.
 */
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class BaseServiceIT {

  private static final DockerImageName POSTGRES = DockerImageName.parse("postgres:18-alpine");
  private static final String SERVICE_NAME = "iam";

  private static final String REDIS_PASSWORD = "redis-test";

  @Container static final PostgreSQLContainer PG = new PostgreSQLContainer(POSTGRES);

  @Container static final GenericContainer<?> REDIS = redis();

  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();
  private final List<ConfigurableApplicationContext> contexts = new ArrayList<>();

  @AfterEach
  void stopServices() {
    contexts.forEach(ConfigurableApplicationContext::close);
  }

  @Test
  void healthIsUpWhenDatabaseIsReachable() throws Exception {
    ConfigurableApplicationContext service = start(PG, newDatabase());

    HttpResponse<String> response = get(service, "/actuator/health");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(json.readTree(response.body()).path("status").asString()).isEqualTo("UP");
  }

  @Test
  void healthIsDownWhenDatabaseIsUnreachable() throws Exception {
    try (PostgreSQLContainer temporaryPg = new PostgreSQLContainer(POSTGRES)) {
      temporaryPg.start();
      ConfigurableApplicationContext service = start(temporaryPg, temporaryPg.getJdbcUrl());
      assertThat(get(service, "/actuator/health").statusCode()).isEqualTo(200);

      temporaryPg.stop();
      HttpResponse<String> response = get(service, "/actuator/health");

      assertThat(response.statusCode()).isEqualTo(503);
      assertThat(json.readTree(response.body()).path("status").asString()).isEqualTo("DOWN");
    }
  }

  @Test
  void healthIsDownWhenRedisIsUnreachable() throws Exception {
    try (GenericContainer<?> temporaryRedis = redis()) {
      temporaryRedis.start();
      ConfigurableApplicationContext service =
          start(PG, newDatabase(), "--REDIS_PORT=" + temporaryRedis.getMappedPort(6379));
      assertThat(get(service, "/actuator/health").statusCode()).isEqualTo(200);

      temporaryRedis.stop();
      HttpResponse<String> response = get(service, "/actuator/health");

      assertThat(response.statusCode()).isEqualTo(503);
      assertThat(json.readTree(response.body()).path("status").asString()).isEqualTo("DOWN");
    }
  }

  @Test
  void actuatorDoesNotExposeManagementEndpoints() throws Exception {
    ConfigurableApplicationContext service = start(PG, newDatabase());

    assertThat(get(service, "/actuator/env").statusCode()).isEqualTo(404);
    assertThat(get(service, "/actuator/beans").statusCode()).isEqualTo(404);
    assertThat(get(service, "/actuator/configprops").statusCode()).isEqualTo(404);
  }

  @Test
  void emptyDatabaseReceivesBaseMigration() throws Exception {
    String database = newDatabase();
    start(PG, database);

    assertThat(migrationHistory(database)).containsExactly("1:true", "2:true", "4:true");
  }

  @Test
  void restartDoesNotReapplyMigrations() throws Exception {
    String database = newDatabase();
    start(PG, database).close();
    Timestamp appliedAt = baseMigrationInstant(database);

    ConfigurableApplicationContext service = start(PG, database);

    assertThat(get(service, "/actuator/health").statusCode()).isEqualTo(200);
    assertThat(migrationHistory(database)).containsExactly("1:true", "2:true", "4:true");
    assertThat(baseMigrationInstant(database)).isEqualTo(appliedAt);
  }

  @Test
  void failedMigrationPreventsStartup(CapturedOutput output) throws Exception {
    String database = newDatabase();
    String locations = "classpath:db/migration,classpath:db/broken-migration";

    assertThatThrownBy(() -> start(PG, database, "--spring.flyway.locations=" + locations))
        .isInstanceOf(Exception.class);

    assertThat(logLines(output)).anyMatch(line -> "ERROR".equals(level(line)));
    assertThat(output.getOut()).contains("V2__broken.sql");
  }

  @Test
  void logsAreJsonWithRequiredFields(CapturedOutput output) throws Exception {
    start(PG, newDatabase());

    List<JsonNode> lines = logLines(output);

    assertThat(lines).isNotEmpty();
    assertThat(lines)
        .allSatisfy(
            line -> {
              assertThat(line.path("@timestamp").asString()).isNotBlank();
              assertThat(level(line)).isNotBlank();
              assertThat(text(line, "message")).isNotNull();
              assertThat(text(line, "service.name")).isEqualTo(SERVICE_NAME);
            });
  }

  private ConfigurableApplicationContext start(
      PostgreSQLContainer pg, String databaseUrl, String... extraArgs) {
    List<String> args = new ArrayList<>();
    args.add("--DB_URL=" + databaseUrl);
    args.add("--DB_USER=" + pg.getUsername());
    args.add("--DB_PASSWORD=" + pg.getPassword());
    args.add("--PORT=0");
    // Only read when a request carries a token, which none of these scenarios sends.
    args.add("--KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow");
    args.add(
        "--KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs");
    // Only called when a session starts, which none of these scenarios does.
    args.add("--KEYCLOAK_URL=http://localhost:8180");
    args.add("--KEYCLOAK_SPA_CLIENT_ID=eventflow-spa");
    args.add("--KEYCLOAK_CLIENT_ID=eventflow-iam");
    args.add("--KEYCLOAK_CLIENT_SECRET=unused");
    args.add("--REDIS_HOST=" + REDIS.getHost());
    args.add("--REDIS_PASSWORD=" + REDIS_PASSWORD);
    // A repeated argument would reach Spring as "a,b", so the default port yields to extraArgs.
    if (Arrays.stream(extraArgs).noneMatch(arg -> arg.startsWith("--REDIS_PORT="))) {
      args.add("--REDIS_PORT=" + REDIS.getMappedPort(6379));
    }
    args.addAll(List.of(extraArgs));
    ConfigurableApplicationContext context =
        new SpringApplicationBuilder(IamApplication.class).run(args.toArray(String[]::new));
    contexts.add(context);
    return context;
  }

  private static GenericContainer<?> redis() {
    return new GenericContainer<>(DockerImageName.parse("redis:8.10-alpine"))
        .withCommand("redis-server", "--requirepass", REDIS_PASSWORD)
        .withExposedPorts(6379);
  }

  private HttpResponse<String> get(ConfigurableApplicationContext service, String path)
      throws Exception {
    String port = service.getEnvironment().getProperty("local.server.port");
    HttpRequest request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static String newDatabase() throws SQLException {
    String name = "test_" + UUID.randomUUID().toString().replace("-", "");
    try (Connection connection = connect(PG.getJdbcUrl());
        Statement statement = connection.createStatement()) {
      statement.execute("CREATE DATABASE " + name);
    }
    return "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/" + name;
  }

  private static Connection connect(String url) throws SQLException {
    return DriverManager.getConnection(url, PG.getUsername(), PG.getPassword());
  }

  private static List<String> migrationHistory(String database) throws SQLException {
    List<String> history = new ArrayList<>();
    try (Connection connection = connect(database);
        Statement statement = connection.createStatement();
        ResultSet rows =
            statement.executeQuery(
                "SELECT version, success FROM flyway_schema_history ORDER BY installed_rank")) {
      while (rows.next()) {
        history.add(rows.getString("version") + ":" + rows.getBoolean("success"));
      }
    }
    return history;
  }

  private static Timestamp baseMigrationInstant(String database) throws SQLException {
    try (Connection connection = connect(database);
        Statement statement = connection.createStatement();
        ResultSet row =
            statement.executeQuery(
                "SELECT installed_on FROM flyway_schema_history WHERE version = '1'")) {
      row.next();
      return row.getTimestamp("installed_on");
    }
  }

  private List<JsonNode> logLines(CapturedOutput output) {
    return output.getOut().lines().filter(line -> !line.isBlank()).map(json::readTree).toList();
  }

  private static String level(JsonNode line) {
    return text(line, "log.level");
  }

  /** Reads an ECS field by its dotted name; Spring Boot nests the objects. */
  private static String text(JsonNode line, String field) {
    JsonNode value = line.at("/" + field.replace('.', '/'));
    return value.isMissingNode() ? null : value.asString();
  }
}
