package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;

/** Scenarios of the catalogo-eventos spec, with real PostgreSQL, Kafka and Redis. */
@Testcontainers
@SuppressWarnings({"checkstyle:AbbreviationAsWordInName", "checkstyle:LineLength"}) // IT; SQL
class CatalogoApiIT {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  @Container
  static final GenericContainer<?> REDIS =
      new GenericContainer<>(DockerImageName.parse("redis:8-alpine")).withExposedPorts(6379);

  private static final Instant BASE =
      Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
  private static ApiTestKit kit;

  private final UUID organizer = UUID.randomUUID();
  private String token;

  @BeforeAll
  static void start() throws Exception {
    kit = ApiTestKit.start(PG, KAFKA, REDIS, null);
  }

  @AfterAll
  static void stop() {
    kit.close();
  }

  @BeforeEach
  void clean() throws Exception {
    kit.jdbc.sql("DELETE FROM outbox").update();
    kit.jdbc.sql("DELETE FROM evento").update();
    token = kit.token(organizer, "ORGANIZADOR");
    REDIS.execInContainer("redis-cli", "flushall");
  }

  // ---- list, search and filters ----------------------------------------------------------------

  @Test
  void searchByNameIgnoresCaseAndTreatsSpecialCharactersAsText() throws Exception {
    published("Rock in Rio", "Rio", "MUSICA", "2099-05-01T20:00:00Z");
    published("Festival Jazz", "Rio", "MUSICA", "2099-06-01T20:00:00Z");
    published("Festa 100% Rock", "Rio", "MUSICA", "2099-07-01T20:00:00Z");
    published("Festa 1000", "Rio", "MUSICA", "2099-08-01T20:00:00Z");

    assertThat(names("q=rock")).containsExactly("Rock in Rio", "Festa 100% Rock");
    assertThat(names("q=100%25")).containsExactly("Festa 100% Rock");
    assertThat(names("q=_")).isEmpty();
  }

  @Test
  void cityCategoryAndPeriodFiltersCombine() throws Exception {
    published("A", "Porto Alegre", "MUSICA", "2099-05-01T20:00:00Z");
    published("B", "Porto Alegre", "TEATRO", "2099-05-02T20:00:00Z");
    published("C", "Canoas", "MUSICA", "2099-05-03T20:00:00Z");
    published("D", "Porto Alegre", "MUSICA", "2099-09-01T20:00:00Z");

    assertThat(
            names(
                "cidade=porto%20alegre&categoria=musica&de=2099-05-01T00:00:00Z&ate=2099-06-01T00:00:00Z"))
        .containsExactly("A");
    assertThat(names("de=2099-05-02T20:00:00Z&ate=2099-05-03T20:00:00Z")).containsExactly("B");
  }

  @Test
  void onlyPublishedEventsAppear() throws Exception {
    published("Publicado", "Rio", "MUSICA", "2099-05-01T20:00:00Z");
    draft("Rascunho");
    String closed = published("Encerrado", "Rio", "MUSICA", "2099-05-02T20:00:00Z");
    kit.jdbc
        .sql("UPDATE evento SET estado = 'ENCERRADO' WHERE id = ?")
        .param(UUID.fromString(closed))
        .update();

    assertThat(names("")).containsExactly("Publicado");
  }

  @Test
  void pagination() throws Exception {
    for (int i = 0; i < 25; i++) {
      published("E" + i, "Rio", "MUSICA", "2099-05-01T20:00:00Z");
    }

    JsonNode page = kit.body(kit.get("/catalogo/eventos?size=10&page=2", null));

    assertThat(page.path("itens").size()).isEqualTo(5);
    assertThat(page.path("total").asInt()).isEqualTo(25);
    assertThat(page.path("totalPages").asInt()).isEqualTo(3);
  }

  @Test
  void invalidParametersAreBadRequests() throws Exception {
    for (String query : new String[] {"size=0", "size=101", "page=-1", "de=ontem"}) {
      assertThat(kit.get("/catalogo/eventos?" + query, null).statusCode()).as(query).isEqualTo(400);
    }
  }

  // ---- event page ------------------------------------------------------------------------------

  @Test
  void detailShowsSectorsWithTheLotOnSaleAndAvailability() throws Exception {
    String id = fullyPublished("Show");
    String sector = sectorId(id, "Pista");
    lot(id, sector, "Vigente", "50.00", 80, -1, 10);

    JsonNode detail = kit.body(kit.get("/catalogo/eventos/" + id, null));

    assertThat(detail.path("evento").path("nome").asString()).isEqualTo("Show");
    JsonNode pista = detail.path("setores").get(0);
    assertThat(pista.path("loteVigente").path("preco").decimalValue())
        .isEqualByComparingTo("50.00");
    assertThat(pista.path("loteVigente").path("quantidadeDisponivel").asInt()).isEqualTo(80);
    assertThat(pista.path("disponivel").asBoolean()).isTrue();
    JsonNode plateia = detail.path("setores").get(1);
    assertThat(plateia.path("assentosLivres").asInt()).isEqualTo(6);
    assertThat(plateia.path("loteVigente").isNull()).isTrue();
    assertThat(plateia.path("disponivel").asBoolean()).isFalse();
  }

  @Test
  void numberedSectorWithoutFreeSeatsIsNotAvailable() throws Exception {
    String id = fullyPublished("Show");
    lot(id, sectorId(id, "Plateia"), "Unico", "20.00", 6, -1, 10);
    kit.jdbc.sql("UPDATE assento SET estado = 'VENDIDO'").update();
    invalidateBySql();

    JsonNode plateia = kit.body(kit.get("/catalogo/eventos/" + id, null)).path("setores").get(1);

    assertThat(plateia.path("assentosLivres").asInt()).isZero();
    assertThat(plateia.path("disponivel").asBoolean()).isFalse();
  }

  @Test
  void unpublishedOrUnknownEventsAreNotFound() throws Exception {
    String rascunho = draft("Rascunho");

    assertThat(kit.get("/catalogo/eventos/" + rascunho, null).statusCode()).isEqualTo(404);
    assertThat(kit.get("/catalogo/eventos/" + UUID.randomUUID(), null).statusCode()).isEqualTo(404);
  }

  // ---- cache and invalidation ------------------------------------------------------------------

  @Test
  void theSecondVisitComesFromTheCache() throws Exception {
    String id = published("Original", "Rio", "MUSICA", "2099-05-01T20:00:00Z");
    assertThat(names("")).containsExactly("Original");

    kit.jdbc
        .sql("UPDATE evento SET nome = 'Alterado fora da aplicação' WHERE id = ?")
        .param(UUID.fromString(id))
        .update();

    assertThat(names("")).containsExactly("Original");
    // A key never read before asks the database, which does have the new name: proof of the cache.
    assertThat(names("q=alterado")).containsExactly("Alterado fora da aplicação");
  }

  @Test
  void differentFiltersDoNotShareAnEntry() throws Exception {
    published("Rock", "Rio", "MUSICA", "2099-05-01T20:00:00Z");
    published("Jazz", "Rio", "MUSICA", "2099-05-02T20:00:00Z");

    assertThat(names("q=rock")).containsExactly("Rock");
    assertThat(names("q=jazz")).containsExactly("Jazz");
  }

  @Test
  void publishingMakesTheEventAppearOnTheNextRead() throws Exception {
    assertThat(names("")).isEmpty();

    published("Novo", "Rio", "MUSICA", "2099-05-01T20:00:00Z");

    assertThat(names("")).containsExactly("Novo");
  }

  @Test
  void closingOrCancellingRemovesTheEventFromListAndPage() throws Exception {
    String id = published("Sai", "Rio", "MUSICA", "2099-05-01T20:00:00Z");
    assertThat(names("")).containsExactly("Sai");
    assertThat(kit.get("/catalogo/eventos/" + id, null).statusCode()).isEqualTo(200);

    assertThat(kit.post("/organizador/eventos/" + id + "/encerrar", token, "").statusCode())
        .isEqualTo(200);

    assertThat(names("")).isEmpty();
    assertThat(kit.get("/catalogo/eventos/" + id, null).statusCode()).isEqualTo(404);
  }

  @Test
  void lotChangeShowsTheNewPriceOnTheNextRead() throws Exception {
    String id = fullyPublished("Show");
    String sector = sectorId(id, "Pista");
    String first = lotId(lot(id, sector, "Antigo", "50.00", 80, -1, 10));
    assertThat(price(id)).isEqualByComparingTo("50.00");

    kit.delete("/organizador/eventos/" + id + "/lotes/" + first, token);
    lot(id, sector, "Novo", "75.00", 80, -1, 10);

    assertThat(price(id)).isEqualByComparingTo("75.00");
  }

  @Test
  void newMapShowsTheNewCapacityOnTheNextRead() throws Exception {
    String id = fullyPublished("Show");
    lot(id, sectorId(id, "Pista"), "L", "10.00", 100, -1, 10);
    assertThat(
            kit.body(kit.get("/catalogo/eventos/" + id, null))
                .path("setores")
                .get(0)
                .path("capacidade")
                .asInt())
        .isEqualTo(500);

    kit.put(
        "/organizador/eventos/" + id + "/mapa",
        token,
        "{\"setores\":[" + pista("Pista", 700) + "," + grade("Plateia", 2, 3) + "]}");

    assertThat(
            kit.body(kit.get("/catalogo/eventos/" + id, null))
                .path("setores")
                .get(0)
                .path("capacidade")
                .asInt())
        .isEqualTo(700);
  }

  @Test
  void rolledBackOperationDoesNotInvalidate() throws Exception {
    String id = fullyPublished("Show");
    assertThat(names("")).containsExactly("Show");
    long before = version();

    // Refused (lot over capacity): the transaction is rolled back.
    assertThat(
            kit.post(
                    "/organizador/eventos/" + id + "/lotes",
                    token,
                    lotBody(sectorId(id, "Pista"), "x", "10", 99999, 0, 1))
                .statusCode())
        .isEqualTo(409);

    assertThat(version()).isEqualTo(before);
  }

  @Test
  void theCatalogKeepsAnsweringWhileRedisIsDown() throws Exception {
    published("Resiste", "Rio", "MUSICA", "2099-05-01T20:00:00Z");
    // Paused, not stopped: a restarted container would get another mapped port.
    REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
    try {
      HttpResponse<String> response = kit.get("/catalogo/eventos", null);

      assertThat(response.statusCode()).isEqualTo(200);
      assertThat(kit.body(response).path("itens").get(0).path("nome").asString())
          .isEqualTo("Resiste");
    } finally {
      REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
    }
  }

  // ---- helpers ---------------------------------------------------------------------------------

  private long version() throws Exception {
    String out =
        REDIS.execInContainer("redis-cli", "get", "inventario:catalogo:versao").getStdout().trim();
    return out.isEmpty() ? 0 : Long.parseLong(out);
  }

  private void invalidateBySql() throws Exception {
    REDIS.execInContainer("redis-cli", "incr", "inventario:catalogo:versao");
  }

  private java.util.List<String> names(String query) throws Exception {
    return kit.body(kit.get("/catalogo/eventos?" + query, null))
        .path("itens")
        .valueStream()
        .map(i -> i.path("nome").asString())
        .toList();
  }

  private java.math.BigDecimal price(String id) throws Exception {
    return kit.body(kit.get("/catalogo/eventos/" + id, null))
        .path("setores")
        .get(0)
        .path("loteVigente")
        .path("preco")
        .decimalValue();
  }

  private String draft(String name) throws Exception {
    return draft(name, "Rio", "MUSICA", "2099-05-01T20:00:00Z");
  }

  private String draft(String name, String city, String category, String when) throws Exception {
    String body =
        "{\"nome\":\""
            + name
            + "\",\"descricao\":\"d\",\"categoria\":\""
            + category
            + "\",\"dataHora\":\""
            + when
            + "\",\"local\":\"Arena\",\"cidade\":\""
            + city
            + "\",\"aberturaVendasEm\":\"2099-01-01T00:00:00Z\"}";
    return kit.body(kit.post("/organizador/eventos", token, body)).path("id").asString();
  }

  /** Creates and publishes an event; the preconditions are planted straight in the database. */
  private String published(String name, String city, String category, String when)
      throws Exception {
    String id = draft(name, city, category, when);
    kit.jdbc
        .sql("UPDATE evento SET estado = 'PUBLICADO', imagem_url = '/x.png' WHERE id = ?")
        .param(UUID.fromString(id))
        .update();
    invalidateBySql();
    return id;
  }

  /** A published event with a 500 pista and a numbered sector of 2x3 seats. */
  private String fullyPublished(String name) throws Exception {
    String id = draft(name);
    kit.put(
        "/organizador/eventos/" + id + "/mapa",
        token,
        "{\"setores\":[" + pista("Pista", 500) + "," + grade("Plateia", 2, 3) + "]}");
    kit.jdbc
        .sql("UPDATE evento SET estado = 'PUBLICADO', imagem_url = '/x.png' WHERE id = ?")
        .param(UUID.fromString(id))
        .update();
    invalidateBySql();
    return id;
  }

  private String sectorId(String eventId, String name) {
    return kit.jdbc
        .sql("SELECT id FROM setor WHERE evento_id = ? AND nome = ?")
        .params(java.util.List.of(UUID.fromString(eventId), name))
        .query(UUID.class)
        .single()
        .toString();
  }

  private HttpResponse<String> lot(
      String eventId, String sectorId, String name, String price, int quantity, int fromH, int toH)
      throws Exception {
    return kit.post(
        "/organizador/eventos/" + eventId + "/lotes",
        token,
        lotBody(sectorId, name, price, quantity, fromH, toH));
  }

  private String lotId(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(201);
    return kit.body(response).path("id").asString();
  }

  private static String lotBody(
      String sectorId, String name, String price, int quantity, int fromH, int toH) {
    return "{\"setorId\":\""
        + sectorId
        + "\",\"nome\":\""
        + name
        + "\",\"preco\":"
        + price
        + ",\"quantidade\":"
        + quantity
        + ",\"inicioVenda\":\""
        + BASE.plusSeconds(fromH * 3600L)
        + "\",\"fimVenda\":\""
        + BASE.plusSeconds(toH * 3600L)
        + "\"}";
  }

  private static String pista(String name, int capacity) {
    return "{\"nome\":\"" + name + "\",\"tipo\":\"PISTA\",\"capacidade\":" + capacity + "}";
  }

  private static String grade(String name, int rows, int seats) {
    return "{\"nome\":\""
        + name
        + "\",\"tipo\":\"NUMERADO\",\"grade\":{\"filas\":"
        + rows
        + ",\"assentosPorFila\":"
        + seats
        + "}}";
  }
}
