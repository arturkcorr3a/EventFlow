package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The role matrix of the autorizacao-rbac spec in the Inventário. Routes under a role prefix that
 * do not exist yet still go through authorization: once authorized, they answer 404.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class AuthorizationIT {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  private static ApiTestKit kit;

  @BeforeAll
  static void start() throws Exception {
    kit = ApiTestKit.start(PG, KAFKA, null);
  }

  @AfterAll
  static void stop() {
    kit.close();
  }

  @Test
  void roleRoutesWithoutTokenAreUnauthorized() throws Exception {
    for (String path : new String[] {"/admin/x", "/organizador/eventos", "/operador/x", "/x"}) {
      assertThat(kit.get(path, null).statusCode()).as(path).isEqualTo(401);
    }
  }

  @Test
  void adminRoutesRequireAdmin() throws Exception {
    assertThat(status("/admin/x", "CLIENTE")).isEqualTo(403);
    assertThat(status("/admin/x", "CLIENTE", "ORGANIZADOR", "OPERADOR")).isEqualTo(403);
    assertThat(status("/admin/x")).isEqualTo(403);
    assertThat(status("/admin/x", "ADMIN")).isNotIn(401, 403);
  }

  @Test
  void operadorRoutesRequireOperadorAndAdminDoesNotStandIn() throws Exception {
    assertThat(status("/operador/x", "CLIENTE")).isEqualTo(403);
    assertThat(status("/operador/x", "ADMIN")).isEqualTo(403);
    assertThat(status("/operador/x", "ORGANIZADOR")).isEqualTo(403);
    assertThat(status("/operador/x", "OPERADOR")).isNotIn(401, 403);
  }

  @Test
  void organizadorRoutesRequireOrganizador() throws Exception {
    assertThat(status("/organizador/eventos", "CLIENTE")).isEqualTo(403);
    assertThat(status("/organizador/eventos", "ADMIN", "OPERADOR")).isEqualTo(403);
    assertThat(status("/organizador/eventos", "ORGANIZADOR")).isEqualTo(200);
  }

  @Test
  void otherRoutesAcceptAnyValidToken() throws Exception {
    assertThat(status("/reservas", "CLIENTE")).isNotIn(401, 403);
  }

  @Test
  void catalogAndHealthNeedNoToken() throws Exception {
    assertThat(kit.get("/catalogo/eventos", null).statusCode()).isEqualTo(200);
    String port = kit.service.getEnvironment().getProperty("local.server.port");
    HttpResponse<String> health =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
                    .build(),
                HttpResponse.BodyHandlers.ofString());
    assertThat(health.statusCode()).isEqualTo(200);
  }

  private static int status(String path, String... roles) throws Exception {
    return kit.get(path, kit.token(UUID.randomUUID(), roles)).statusCode();
  }
}
