package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.inventario.application.ComposicaoEvento;
import br.pucrs.eventflow.inventario.domain.Composicao;
import br.pucrs.eventflow.inventario.domain.SetorResumo;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;

/** Scenarios of the mapa-assentos spec over HTTP, with real PostgreSQL, Kafka and signed tokens. */
@Testcontainers
@SuppressWarnings({
  "checkstyle:AbbreviationAsWordInName",
  "checkstyle:LineLength"
}) // IT suffix; SQL
class MapaApiIT {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  /** Sectors come from the database; the test decides whether lots "exist" (US-20). */
  @TestConfiguration
  static class Lots {
    static volatile boolean simulated = false;

    @Bean
    @Primary
    ComposicaoEvento composicaoDeTeste(JdbcClient jdbc) {
      return eventoId ->
          new Composicao(
              jdbc.sql(
                      "SELECT id, nome, tipo, capacidade FROM setor WHERE evento_id = ? ORDER BY ordem")
                  .param(eventoId)
                  .query(
                      (r, n) ->
                          new SetorResumo(
                              r.getObject("id", UUID.class),
                              r.getString("nome"),
                              r.getString("tipo"),
                              r.getInt("capacidade")))
                  .list(),
              simulated);
    }
  }

  private static ApiTestKit kit;

  private final UUID organizer = UUID.randomUUID();
  private String token;

  @BeforeAll
  static void start() throws Exception {
    kit = ApiTestKit.start(PG, KAFKA, Lots.class);
  }

  @AfterAll
  static void stop() {
    kit.close();
  }

  @BeforeEach
  void clean() throws Exception {
    kit.jdbc.sql("DELETE FROM outbox").update();
    kit.jdbc.sql("DELETE FROM evento").update();
    Lots.simulated = false;
    token = kit.token(organizer, "ORGANIZADOR");
  }

  // ---- definition ------------------------------------------------------------------------------

  @Test
  void generalAdmissionSector() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");

    HttpResponse<String> response = putMap(id, "{\"setores\":[" + pista("Pista", 500) + "]}");

    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode setor = kit.body(response).path("setores").get(0);
    assertThat(setor.path("tipo").asString()).isEqualTo("PISTA");
    assertThat(setor.path("capacidade").asInt()).isEqualTo(500);
    assertThat(setor.path("filas").size()).isZero();
    assertThat(seatCount(id)).isZero();
  }

  @Test
  void gridCreatesLabelledRowsAndFreeSeats() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");

    HttpResponse<String> response = putMap(id, "{\"setores\":[" + grade("Plateia", 3, 4) + "]}");

    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode setor = kit.body(response).path("setores").get(0);
    assertThat(setor.path("capacidade").asInt()).isEqualTo(12);
    assertThat(setor.path("filas").valueStream().map(f -> f.path("rotulo").asString()))
        .containsExactly("A", "B", "C");
    assertThat(setor.path("filas").get(0).path("assentos").asInt()).isEqualTo(4);
    assertThat(seatCount(id)).isEqualTo(12);
    assertThat(
            kit.jdbc
                .sql(
                    "SELECT count(*) FROM assento a JOIN fila f ON f.id = a.fila_id JOIN setor s ON s.id = f.setor_id WHERE s.evento_id = ? AND a.estado = 'LIVRE'")
                .param(UUID.fromString(id))
                .query(Long.class)
                .single())
        .isEqualTo(12);
  }

  @Test
  void explicitRowsAndAnImportedFileWithAllThreeShapes() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    String file =
        """
        {"setores":[
          {"nome":"Pista","tipo":"PISTA","capacidade":300},
          {"nome":"Plateia","tipo":"NUMERADO","grade":{"filas":2,"assentosPorFila":5}},
          {"nome":"Camarote","tipo":"NUMERADO","filas":[{"rotulo":"VIP1","assentos":6},{"rotulo":"VIP2","assentos":8}]}
        ]}
        """;

    JsonNode map = kit.body(putMap(id, file));

    assertThat(map.path("setores").valueStream().map(s -> s.path("capacidade").asInt()))
        .containsExactly(300, 10, 14);
    assertThat(map.path("setores").get(2).path("filas").get(1).path("rotulo").asString())
        .isEqualTo("VIP2");
    assertThat(seatCount(id)).isEqualTo(24);
  }

  @Test
  void invalidMapIsABadRequestListingTheProblemsAndKeepsThePreviousMap() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + pista("Pista", 10) + "]}");

    HttpResponse<String> response =
        putMap(
            id,
            "{\"setores\":["
                + pista("A", 10)
                + ","
                + pista("a", 20)
                + ","
                + pista("Zero", 0)
                + ","
                + grade("Vazia", 0, 5)
                + "]}");

    assertThat(response.statusCode()).isEqualTo(400);
    JsonNode body = kit.body(response);
    assertThat(body.path("codigo").asString()).isEqualTo("MAPA_INVALIDO");
    assertThat(body.path("problemas").size()).isEqualTo(3);
    JsonNode current = kit.body(kit.get("/organizador/eventos/" + id + "/mapa", token));
    assertThat(current.path("setores").size()).isEqualTo(1);
    assertThat(current.path("setores").get(0).path("nome").asString()).isEqualTo("Pista");
  }

  @Test
  void emptyMapAndMalformedBodyAreBadRequests() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");

    assertThat(putMap(id, "{\"setores\":[]}").statusCode()).isEqualTo(400);
    assertThat(putMap(id, "{}").statusCode()).isEqualTo(400);
    assertThat(putMap(id, "not json").statusCode()).isEqualTo(400);
    assertThat(putMap(id, "{\"setores\":[{\"nome\":\"X\",\"tipo\":\"VIP\"}]}").statusCode())
        .isEqualTo(400);
  }

  @Test
  void seatLimitIsEnforcedAndTheLargestAllowedMapIsStored() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");

    assertThat(
            putMap(
                    id,
                    "{\"setores\":[" + grade("Max", 200, 250) + "," + grade("Mais um", 1, 1) + "]}")
                .statusCode())
        .isEqualTo(400);
    assertThat(seatCount(id)).isZero();

    long started = System.currentTimeMillis();
    HttpResponse<String> response = putMap(id, "{\"setores\":[" + grade("Max", 200, 250) + "]}");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(seatCount(id)).isEqualTo(50_000);
    assertThat(System.currentTimeMillis() - started).isLessThan(20_000);
  }

  // ---- identity and replacement ----------------------------------------------------------------

  @Test
  void seatsThatStayKeepTheirIdAndState() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + grade("Plateia", 2, 3) + "]}");
    String idBefore = seatId(id, "Plateia", "B", "2");
    kit.jdbc
        .sql("UPDATE assento SET estado = 'RESERVADO' WHERE id = ?")
        .param(UUID.fromString(idBefore))
        .update();

    HttpResponse<String> response =
        putMap(id, "{\"setores\":[" + grade("Plateia", 3, 3) + "," + pista("Pista", 50) + "]}");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(seatId(id, "Plateia", "B", "2")).isEqualTo(idBefore);
    assertThat(seatState(idBefore)).isEqualTo("RESERVADO");
    assertThat(seatCount(id)).isEqualTo(9);
  }

  @Test
  void shrinkingRowsRemovesTheSeatsBeyondTheNewSize() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + grade("Plateia", 3, 5) + "]}");

    putMap(id, "{\"setores\":[" + grade("Plateia", 2, 2) + "]}");

    assertThat(seatCount(id)).isEqualTo(4);
    assertThat(rowCount(id)).isEqualTo(2);
  }

  @Test
  void changingASectorTypeReplacesIt() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + grade("Area", 2, 2) + "]}");

    JsonNode map = kit.body(putMap(id, "{\"setores\":[" + pista("Area", 80) + "]}"));

    assertThat(map.path("setores").get(0).path("tipo").asString()).isEqualTo("PISTA");
    assertThat(seatCount(id)).isZero();
    assertThat(rowCount(id)).isZero();
  }

  @Test
  void twoSimultaneousReplacementsLeaveAConsistentMap() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    CompletableFuture<HttpResponse<String>> a =
        CompletableFuture.supplyAsync(
            () -> unchecked(() -> putMap(id, "{\"setores\":[" + grade("P", 20, 20) + "]}")));
    CompletableFuture<HttpResponse<String>> b =
        CompletableFuture.supplyAsync(
            () -> unchecked(() -> putMap(id, "{\"setores\":[" + grade("P", 10, 10) + "]}")));

    assertThat(a.get().statusCode()).isEqualTo(200);
    assertThat(b.get().statusCode()).isEqualTo(200);

    long capacity =
        kit.jdbc
            .sql("SELECT capacidade FROM setor WHERE evento_id = ?")
            .param(UUID.fromString(id))
            .query(Long.class)
            .single();
    assertThat(seatCount(id)).isEqualTo(capacity).isIn(400L, 100L);
  }

  // ---- sales open ------------------------------------------------------------------------------

  @Test
  void afterOpeningFreeSeatsMayBeRemoved() throws Exception {
    String id = createEvent("2026-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + grade("Plateia", 2, 5) + "]}");
    kit.jdbc
        .sql("UPDATE evento SET estado = 'PUBLICADO' WHERE id = ?")
        .param(UUID.fromString(id))
        .update();

    HttpResponse<String> response = putMap(id, "{\"setores\":[" + grade("Plateia", 1, 3) + "]}");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(seatCount(id)).isEqualTo(3);
  }

  @Test
  void afterOpeningAReservedSeatCannotBeRemovedAndNothingChanges() throws Exception {
    String id = createEvent("2026-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + grade("Plateia", 2, 5) + "]}");
    kit.jdbc
        .sql("UPDATE evento SET estado = 'PUBLICADO' WHERE id = ?")
        .param(UUID.fromString(id))
        .update();
    String reserved = seatId(id, "Plateia", "A", "4");
    kit.jdbc
        .sql("UPDATE assento SET estado = 'RESERVADO' WHERE id = ?")
        .param(UUID.fromString(reserved))
        .update();

    HttpResponse<String> response = putMap(id, "{\"setores\":[" + grade("Plateia", 1, 3) + "]}");

    assertThat(response.statusCode()).isEqualTo(409);
    JsonNode body = kit.body(response);
    assertThat(body.path("codigo").asString()).isEqualTo("ASSENTO_EM_USO");
    assertThat(body.path("assentos").valueStream().map(JsonNode::asString))
        .containsExactly("Plateia/A-4");
    assertThat(seatCount(id)).isEqualTo(10);
    assertThat(seatState(reserved)).isEqualTo("RESERVADO");
  }

  @Test
  void draftPastTheOpeningDateIsProtectedAndSoldSeatsToo() throws Exception {
    String id = createEvent("2026-01-01T00:00:00Z"); // opening already passed, still a draft
    putMap(id, "{\"setores\":[" + grade("Plateia", 1, 5) + "]}");
    kit.jdbc
        .sql("UPDATE assento SET estado = 'VENDIDO' WHERE id = ?")
        .param(UUID.fromString(seatId(id, "Plateia", "A", "5")))
        .update();

    assertThat(putMap(id, "{\"setores\":[" + pista("Outro", 10) + "]}").statusCode())
        .isEqualTo(409);
    assertThat(putMap(id, "{\"setores\":[" + grade("Plateia", 1, 6) + "]}").statusCode())
        .isEqualTo(200);
  }

  @Test
  void draftBeforeOpeningReplacesFreelyEvenWithSeatsMarked() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + grade("Plateia", 1, 5) + "]}");
    kit.jdbc.sql("UPDATE assento SET estado = 'RESERVADO'").update();

    assertThat(putMap(id, "{\"setores\":[" + pista("Outro", 10) + "]}").statusCode())
        .isEqualTo(200);
  }

  // ---- access ----------------------------------------------------------------------------------

  @Test
  void otherOrganizerSeesNotFoundAndChangesNothing() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + pista("Pista", 10) + "]}");
    String other = kit.token(UUID.randomUUID(), "ORGANIZADOR");

    assertThat(
            kit.put(
                    "/organizador/eventos/" + id + "/mapa",
                    other,
                    "{\"setores\":[" + pista("X", 1) + "]}")
                .statusCode())
        .isEqualTo(404);
    assertThat(kit.get("/organizador/eventos/" + id + "/mapa", other).statusCode()).isEqualTo(404);
    assertThat(
            kit.body(kit.get("/organizador/eventos/" + id + "/mapa", token))
                .path("setores")
                .get(0)
                .path("nome")
                .asString())
        .isEqualTo("Pista");
  }

  @Test
  void closedAndCancelledEventsRefuseANewMapButCanBeRead() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + pista("Pista", 10) + "]}");
    kit.jdbc.sql("UPDATE evento SET estado = 'CANCELADO'").update();

    assertThat(putMap(id, "{\"setores\":[" + pista("X", 1) + "]}").statusCode()).isEqualTo(409);
    assertThat(kit.get("/organizador/eventos/" + id + "/mapa", token).statusCode()).isEqualTo(200);
  }

  @Test
  void tokenAndRoleAreRequired() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    String body = "{\"setores\":[" + pista("Pista", 10) + "]}";

    assertThat(kit.put("/organizador/eventos/" + id + "/mapa", null, body).statusCode())
        .isEqualTo(401);
    assertThat(
            kit.put("/organizador/eventos/" + id + "/mapa", kit.token(organizer, "CLIENTE"), body)
                .statusCode())
        .isEqualTo(403);
    assertThat(
            kit.get("/organizador/eventos/" + id + "/mapa", kit.token(organizer, "ADMIN"))
                .statusCode())
        .isEqualTo(403);
  }

  @Test
  void eventWithoutMapReadsAsEmpty() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");

    HttpResponse<String> response = kit.get("/organizador/eventos/" + id + "/mapa", token);

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(kit.body(response).path("setores").size()).isZero();
  }

  @Test
  void readKeepsTheDefinitionOrder() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(
        id,
        "{\"setores\":["
            + pista("Zeta", 5)
            + ","
            + grade("Alfa", 2, 2)
            + ","
            + pista("Meio", 7)
            + "]}");

    JsonNode map = kit.body(kit.get("/organizador/eventos/" + id + "/mapa", token));

    assertThat(map.path("setores").valueStream().map(s -> s.path("nome").asString()))
        .containsExactly("Zeta", "Alfa", "Meio");
    assertThat(map.path("setores").get(1).path("filas").size()).isEqualTo(2);
  }

  // ---- publication -----------------------------------------------------------------------------

  @Test
  void withAMapButNoLotThePublicationOnlyMissesTheLot() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + pista("Pista", 10) + "]}");
    giveImage(id);

    HttpResponse<String> response = kit.post("/organizador/eventos/" + id + "/publicar", token, "");

    assertThat(response.statusCode()).isEqualTo(422);
    assertThat(kit.body(response).path("pendencias").valueStream().map(JsonNode::asString))
        .containsExactly("SEM_LOTE");
  }

  @Test
  void theRealCompositionReadsTheSectorsAndHasNoLotYet() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + pista("Pista", 10) + "," + grade("Plateia", 2, 2) + "]}");

    ComposicaoEvento real =
        kit.service.getBeansOfType(ComposicaoEvento.class).values().stream()
            .filter(c -> c.getClass().getSimpleName().equals("ComposicaoJdbc"))
            .findFirst()
            .orElseThrow();
    Composicao composicao = real.de(UUID.fromString(id));

    assertThat(composicao.setores())
        .extracting(SetorResumo::nome)
        .containsExactly("Pista", "Plateia");
    assertThat(composicao.setores()).extracting(SetorResumo::capacidade).containsExactly(10, 4);
    assertThat(composicao.possuiLote()).isFalse();
  }

  @Test
  void eventPublishedCarriesTheSectors() throws Exception {
    String id = createEvent("2099-01-01T00:00:00Z");
    putMap(id, "{\"setores\":[" + pista("Pista", 10) + "," + grade("Plateia", 2, 2) + "]}");
    giveImage(id);
    Lots.simulated = true;

    assertThat(kit.post("/organizador/eventos/" + id + "/publicar", token, "").statusCode())
        .isEqualTo(200);

    JsonNode payload =
        kit.json.readTree(kit.awaitMessage("inventario.eventos", id).value()).path("payload");
    assertThat(payload.path("setores").size()).isEqualTo(2);
    assertThat(payload.path("setores").get(0).path("nome").asString()).isEqualTo("Pista");
    assertThat(payload.path("setores").get(0).path("tipo").asString()).isEqualTo("PISTA");
    assertThat(payload.path("setores").get(1).path("capacidade").asInt()).isEqualTo(4);
    assertThat(payload.path("setores").get(1).path("setorId").asString()).isNotBlank();
  }

  // ---- helpers ---------------------------------------------------------------------------------

  private String createEvent(String opening) throws Exception {
    String body =
        "{\"nome\":\"Show\",\"descricao\":\"d\",\"categoria\":\"MUSICA\",\"dataHora\":\"2099-12-31T20:00:00Z\","
            + "\"local\":\"Arena\",\"cidade\":\"POA\",\"aberturaVendasEm\":\""
            + opening
            + "\"}";
    return kit.body(kit.post("/organizador/eventos", token, body)).path("id").asString();
  }

  private void giveImage(String id) {
    kit.jdbc
        .sql("UPDATE evento SET imagem_url = '/api/inventario/imagens/x.png' WHERE id = ?")
        .param(UUID.fromString(id))
        .update();
  }

  private HttpResponse<String> putMap(String id, String body) throws Exception {
    return kit.put("/organizador/eventos/" + id + "/mapa", token, body);
  }

  private static String pista(String nome, int capacidade) {
    return "{\"nome\":\"" + nome + "\",\"tipo\":\"PISTA\",\"capacidade\":" + capacidade + "}";
  }

  private static String grade(String nome, int filas, int assentos) {
    return "{\"nome\":\""
        + nome
        + "\",\"tipo\":\"NUMERADO\",\"grade\":{\"filas\":"
        + filas
        + ",\"assentosPorFila\":"
        + assentos
        + "}}";
  }

  private long seatCount(String eventId) {
    return kit.jdbc
        .sql(
            "SELECT count(*) FROM assento a JOIN fila f ON f.id = a.fila_id JOIN setor s ON s.id = f.setor_id WHERE s.evento_id = ?")
        .param(UUID.fromString(eventId))
        .query(Long.class)
        .single();
  }

  private long rowCount(String eventId) {
    return kit.jdbc
        .sql("SELECT count(*) FROM fila f JOIN setor s ON s.id = f.setor_id WHERE s.evento_id = ?")
        .param(UUID.fromString(eventId))
        .query(Long.class)
        .single();
  }

  private String seatId(String eventId, String sector, String row, String number) {
    return kit.jdbc
        .sql(
            "SELECT a.id FROM assento a JOIN fila f ON f.id = a.fila_id JOIN setor s ON s.id = f.setor_id WHERE s.evento_id = ? AND s.nome = ? AND f.rotulo = ? AND a.numero = ?")
        .params(List.of(UUID.fromString(eventId), sector, row, number))
        .query(UUID.class)
        .single()
        .toString();
  }

  private String seatState(String seatId) {
    return kit.jdbc
        .sql("SELECT estado FROM assento WHERE id = ?")
        .param(UUID.fromString(seatId))
        .query(String.class)
        .single();
  }

  private static <T> T unchecked(ThrowingSupplier<T> supplier) {
    try {
      return supplier.get();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private interface ThrowingSupplier<T> {
    T get() throws Exception;
  }

  @SuppressWarnings("unused")
  private static Map<String, Object> unused() {
    return Map.of();
  }
}
