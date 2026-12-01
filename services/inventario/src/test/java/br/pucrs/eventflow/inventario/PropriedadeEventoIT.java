package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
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
 * Scenario "Outro Organizador tenta alterar o evento e o que depende dele" of the autorizacao-rbac
 * spec: every write route of an event owned by someone else answers 404 and changes nothing.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class PropriedadeEventoIT {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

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
  void anotherOrganizerCannotChangeTheEventNorWhatDependsOnIt() throws Exception {
    String owner = kit.token(UUID.randomUUID(), "ORGANIZADOR");
    String event = createdId(kit.post("/organizador/eventos", owner, event("Show")));
    String path = "/organizador/eventos/" + event;
    HttpResponse<String> map =
        kit.put(path + "/mapa", owner, "{\"setores\":[" + pista("Pista", 100) + "]}");
    assertThat(map.statusCode()).isEqualTo(200);
    String sector = kit.body(map).path("setores").get(0).path("id").asString();
    String lot = createdId(kit.post(path + "/lotes", owner, lot(sector, "1º lote")));
    String intruder = kit.token(UUID.randomUUID(), "ORGANIZADOR");

    Map<String, HttpResponse<String>> attempts =
        Map.of(
            "PUT evento", kit.put(path, intruder, event("Roubado")),
            "publicar", kit.post(path + "/publicar", intruder, ""),
            "encerrar", kit.post(path + "/encerrar", intruder, ""),
            "cancelar", kit.post(path + "/cancelar", intruder, ""),
            "imagem", upload(path + "/imagem", intruder),
            "PUT mapa", kit.put(path + "/mapa", intruder, "{\"setores\":[" + pista("X", 1) + "]}"),
            "POST lote", kit.post(path + "/lotes", intruder, lot(sector, "intruso")),
            "PUT lote", kit.put(path + "/lotes/" + lot, intruder, lot(sector, "intruso")),
            "DELETE lote", kit.delete(path + "/lotes/" + lot, intruder));

    attempts.forEach(
        (route, response) -> assertThat(response.statusCode()).as(route).isEqualTo(404));
    // Same answer as for an event that does not exist.
    assertThat(kit.put(path, intruder, event("Roubado")).body())
        .isEqualTo(
            kit.put("/organizador/eventos/" + UUID.randomUUID(), intruder, event("Roubado"))
                .body());
    Map<String, Object> row =
        kit.jdbc
            .sql("SELECT nome, estado, imagem_url FROM evento WHERE id = ?")
            .param(UUID.fromString(event))
            .query()
            .singleRow();
    assertThat(row.get("nome")).isEqualTo("Show");
    assertThat(row.get("estado")).isEqualTo("RASCUNHO");
    assertThat(row.get("imagem_url")).isNull();
    assertThat(kit.jdbc.sql("SELECT nome FROM setor").query(String.class).list())
        .containsExactly("Pista");
    assertThat(kit.jdbc.sql("SELECT nome FROM lote").query(String.class).list())
        .containsExactly("1º lote");
  }

  private String createdId(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(201);
    return kit.body(response).path("id").asString();
  }

  private HttpResponse<String> upload(String path, String token) throws Exception {
    String boundary = "----it" + UUID.randomUUID();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"arquivo\"; filename=\"a.png\""
                + "\r\nContent-Type: application/octet-stream\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
    out.write(PNG);
    out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(kit.base + path))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .PUT(BodyPublishers.ofByteArray(out.toByteArray()))
            .build();
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static String event(String nome) {
    return "{\"nome\":\""
        + nome
        + "\",\"descricao\":\"d\",\"categoria\":\"MUSICA\",\"dataHora\":\"2099-12-31T20:00:00Z\","
        + "\"local\":\"Arena\",\"cidade\":\"POA\",\"aberturaVendasEm\":\"2099-01-01T00:00:00Z\"}";
  }

  private static String pista(String nome, int capacidade) {
    return "{\"nome\":\"" + nome + "\",\"tipo\":\"PISTA\",\"capacidade\":" + capacidade + "}";
  }

  private static String lot(String setorId, String nome) {
    return "{\"setorId\":\""
        + setorId
        + "\",\"nome\":\""
        + nome
        + "\",\"preco\":10,\"quantidade\":10,"
        + "\"inicioVenda\":\"2099-01-01T00:00:00Z\",\"fimVenda\":\"2099-06-01T00:00:00Z\"}";
  }
}
