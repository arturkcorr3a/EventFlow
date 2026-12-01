package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;

/**
 * Scenarios of the lotes-venda spec over HTTP, with real PostgreSQL, Kafka and signed tokens. The
 * map and the lots are the real ones: publication works end to end.
 */
@Testcontainers
@SuppressWarnings({"checkstyle:AbbreviationAsWordInName", "checkstyle:LineLength"}) // IT; SQL
class LoteApiIT {

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  /** One instant for every period of the class, so that periods built apart line up exactly. */
  private static final Instant BASE =
      Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS);

  private static ApiTestKit kit;

  private final UUID organizer = UUID.randomUUID();
  private String token;
  private String eventId;
  private String sectorId;

  @BeforeAll
  static void start() throws Exception {
    kit = ApiTestKit.start(PG, KAFKA, null);
  }

  @AfterAll
  static void stop() {
    kit.close();
  }

  @BeforeEach
  void newEventWithGeneralAdmissionSectorOfCapacity500() throws Exception {
    kit.jdbc.sql("DELETE FROM outbox").update();
    kit.jdbc.sql("DELETE FROM evento").update();
    token = kit.token(organizer, "ORGANIZADOR");
    eventId = createEvent();
    sectorId = defineMap(eventId, "Pista", 500);
  }

  // ---- creation --------------------------------------------------------------------------------

  @Test
  void createsLotWithAllTicketsAvailable() throws Exception {
    HttpResponse<String> response = postLot(eventId, lot(sectorId, "1º lote", "50.00", 100, 0, 24));

    assertThat(response.statusCode()).isEqualTo(201);
    JsonNode lot = kit.body(response);
    assertThat(lot.path("quantidadeDisponivel").asInt()).isEqualTo(100);
    assertThat(lot.path("preco").decimalValue()).isEqualByComparingTo("50.00");
    assertThat(lot.path("setorNome").asString()).isEqualTo("Pista");
    assertThat(lot.path("ordem").asInt()).isEqualTo(1);
  }

  @Test
  void invalidFieldsAreBadRequestAndStoreNothing() throws Exception {
    assertThat(postLot(eventId, lot(sectorId, "x", "50.00", 100, 5, 5)).statusCode())
        .isEqualTo(400);
    assertThat(postLot(eventId, lot(sectorId, "x", "10.999", 100, 0, 5)).statusCode())
        .isEqualTo(400);
    assertThat(postLot(eventId, lot(sectorId, "x", "-1", 100, 0, 5)).statusCode()).isEqualTo(400);
    assertThat(postLot(eventId, lot(sectorId, "x", "10", 0, 0, 5)).statusCode()).isEqualTo(400);
    assertThat(postLot(eventId, lot(sectorId, " ", "10", 5, 0, 5)).statusCode()).isEqualTo(400);
    assertThat(postLot(eventId, "{}").statusCode()).isEqualTo(400);
    assertThat(postLot(eventId, "not json").statusCode()).isEqualTo(400);
    HttpResponse<String> response = postLot(eventId, lot(sectorId, "x", "50.00", 100, 5, 5));
    assertThat(kit.body(response).path("codigo").asString()).isEqualTo("LOTE_INVALIDO");
    assertThat(lotCount()).isZero();
  }

  @Test
  void sectorOfAnotherEventIsBadRequest() throws Exception {
    String other = createEvent();
    String otherSector = defineMap(other, "Camarote", 50);

    assertThat(postLot(eventId, lot(otherSector, "x", "10", 5, 0, 5)).statusCode()).isEqualTo(400);
    assertThat(postLot(eventId, lot(UUID.randomUUID().toString(), "x", "10", 5, 0, 5)).statusCode())
        .isEqualTo(400);
    assertThat(lotCount()).isZero();
  }

  // ---- capacity and periods --------------------------------------------------------------------

  @Test
  void lotsUpToTheCapacityAreAcceptedAndOneMoreIsNot() throws Exception {
    assertThat(postLot(eventId, lot(sectorId, "a", "10", 200, 0, 10)).statusCode()).isEqualTo(201);
    assertThat(postLot(eventId, lot(sectorId, "b", "10", 200, 10, 20)).statusCode()).isEqualTo(201);

    HttpResponse<String> over = postLot(eventId, lot(sectorId, "c", "10", 101, 20, 30));

    assertThat(over.statusCode()).isEqualTo(409);
    assertThat(kit.body(over).path("codigo").asString()).isEqualTo("CAPACIDADE_EXCEDIDA");
    assertThat(postLot(eventId, lot(sectorId, "c", "10", 100, 20, 30)).statusCode()).isEqualTo(201);
    assertThat(lotCount()).isEqualTo(3);
  }

  @Test
  void contiguousPeriodsAreAcceptedAndOverlapsAreNot() throws Exception {
    assertThat(postLot(eventId, lot(sectorId, "a", "10", 10, 0, 10)).statusCode()).isEqualTo(201);
    assertThat(postLot(eventId, lot(sectorId, "b", "10", 10, 10, 20)).statusCode()).isEqualTo(201);

    HttpResponse<String> overlap = postLot(eventId, lot(sectorId, "c", "10", 10, 5, 15));

    assertThat(overlap.statusCode()).isEqualTo(409);
    assertThat(kit.body(overlap).path("codigo").asString()).isEqualTo("PERIODO_SOBREPOSTO");
  }

  @Test
  void differentSectorsMaySharePeriod() throws Exception {
    String other = defineMap(eventId, "Pista", 500, "Camarote", 50);
    String camarote = sectorIdByName("Camarote");

    assertThat(postLot(eventId, lot(sectorId, "a", "10", 10, 0, 10)).statusCode()).isEqualTo(201);
    assertThat(postLot(eventId, lot(camarote, "a", "90", 10, 0, 10)).statusCode()).isEqualTo(201);
    assertThat(other).isNotBlank();
  }

  @Test
  void simultaneousCreationsNeverExceedTheCapacity() throws Exception {
    List<CompletableFuture<Integer>> calls = new ArrayList<>();
    for (int i = 0; i < 6; i++) {
      int slot = i;
      calls.add(
          CompletableFuture.supplyAsync(
              () -> {
                try {
                  return postLot(
                          eventId, lot(sectorId, "L" + slot, "10", 200, slot * 10, slot * 10 + 10))
                      .statusCode();
                } catch (Exception e) {
                  throw new IllegalStateException(e);
                }
              }));
    }
    List<Integer> statuses = new ArrayList<>();
    for (CompletableFuture<Integer> call : calls) {
      statuses.add(call.get());
    }

    assertThat(statuses).filteredOn(s -> s == 201).hasSize(2);
    assertThat(statuses).filteredOn(s -> s == 409).hasSize(4);
    assertThat(kit.jdbc.sql("SELECT sum(quantidade) FROM lote").query(Long.class).single())
        .isEqualTo(400L);
  }

  // ---- reading and the current lot -------------------------------------------------------------

  @Test
  void listShowsTheSituationOfEachLot() throws Exception {
    String first = lotId(postLot(eventId, lot(sectorId, "esgotado", "10", 10, -30, -20)));
    postLot(eventId, lot(sectorId, "vigente", "20", 10, -10, 10));
    postLot(eventId, lot(sectorId, "futuro", "30", 10, 10, 20));
    kit.jdbc
        .sql("UPDATE lote SET quantidade_disponivel = 0 WHERE id = ?")
        .param(UUID.fromString(first))
        .update();

    JsonNode lots =
        kit.body(kit.get("/organizador/eventos/" + eventId + "/lotes", token)).path("lotes");

    assertThat(lots.valueStream().map(l -> l.path("nome").asString()))
        .containsExactly("esgotado", "vigente", "futuro");
    assertThat(lots.valueStream().map(l -> l.path("situacao").asString()))
        .containsExactly("ESGOTADO", "VIGENTE", "AGUARDANDO");
    assertThat(lots.valueStream().map(l -> l.path("ordem").asInt())).containsExactly(1, 2, 3);
  }

  @Test
  void soldOutLotMakesTheNextOneCurrentEvenBeforeItsStart() throws Exception {
    String first = lotId(postLot(eventId, lot(sectorId, "1", "10", 10, -1, 5)));
    postLot(eventId, lot(sectorId, "2", "20", 10, 48, 96));
    assertThat(situations()).containsExactly("VIGENTE", "AGUARDANDO");

    kit.jdbc
        .sql("UPDATE lote SET quantidade_disponivel = 0 WHERE id = ?")
        .param(UUID.fromString(first))
        .update();

    assertThat(situations()).containsExactly("ESGOTADO", "VIGENTE");
  }

  @Test
  void ticketsReturnedToSoldOutLotPutItBackOnSale() throws Exception {
    String first = lotId(postLot(eventId, lot(sectorId, "1", "10", 10, -1, 5)));
    postLot(eventId, lot(sectorId, "2", "20", 10, 48, 96));
    kit.jdbc
        .sql("UPDATE lote SET quantidade_disponivel = 0 WHERE id = ?")
        .param(UUID.fromString(first))
        .update();
    assertThat(situations()).containsExactly("ESGOTADO", "VIGENTE");

    kit.jdbc
        .sql("UPDATE lote SET quantidade_disponivel = 3 WHERE id = ?")
        .param(UUID.fromString(first))
        .update();

    assertThat(situations()).containsExactly("VIGENTE", "AGUARDANDO");
  }

  @Test
  void anExpiredLotWithGapLeavesNothingOnSale() throws Exception {
    postLot(eventId, lot(sectorId, "1", "10", 10, -10, -1));
    postLot(eventId, lot(sectorId, "2", "20", 10, 5, 10));

    assertThat(situations()).containsExactly("ENCERRADO", "AGUARDANDO");
  }

  // ---- changing and removing -------------------------------------------------------------------

  @Test
  void lotWithoutSalesCanBeChangedAndRemoved() throws Exception {
    String a = lotId(postLot(eventId, lot(sectorId, "a", "10", 300, 0, 10)));
    postLot(eventId, lot(sectorId, "b", "10", 100, 10, 20));

    HttpResponse<String> changed =
        kit.put(
            "/organizador/eventos/" + eventId + "/lotes/" + a,
            token,
            lot(sectorId, "a2", "15.50", 400, 0, 10));

    assertThat(changed.statusCode())
        .isEqualTo(200); // 400 + 100 = 500: its own 300 is not counted twice
    assertThat(kit.body(changed).path("nome").asString()).isEqualTo("a2");
    assertThat(kit.body(changed).path("quantidadeDisponivel").asInt()).isEqualTo(400);
    assertThat(kit.delete("/organizador/eventos/" + eventId + "/lotes/" + a, token).statusCode())
        .isEqualTo(204);
    assertThat(lotCount()).isEqualTo(1);
  }

  @Test
  void changingPastTheCapacityIsRefused() throws Exception {
    String a = lotId(postLot(eventId, lot(sectorId, "a", "10", 300, 0, 10)));
    postLot(eventId, lot(sectorId, "b", "10", 100, 10, 20));

    HttpResponse<String> changed =
        kit.put(
            "/organizador/eventos/" + eventId + "/lotes/" + a,
            token,
            lot(sectorId, "a", "10", 401, 0, 10));

    assertThat(changed.statusCode()).isEqualTo(409);
  }

  @Test
  void lotWithReservedTicketsCannotBeChangedOrRemoved() throws Exception {
    String a = lotId(postLot(eventId, lot(sectorId, "a", "10", 100, 0, 10)));
    kit.jdbc
        .sql("UPDATE lote SET quantidade_disponivel = 99 WHERE id = ?")
        .param(UUID.fromString(a))
        .update();

    HttpResponse<String> put =
        kit.put(
            "/organizador/eventos/" + eventId + "/lotes/" + a,
            token,
            lot(sectorId, "a", "10", 100, 0, 10));
    HttpResponse<String> delete =
        kit.delete("/organizador/eventos/" + eventId + "/lotes/" + a, token);

    assertThat(put.statusCode()).isEqualTo(409);
    assertThat(kit.body(put).path("codigo").asString()).isEqualTo("LOTE_COM_VENDAS");
    assertThat(delete.statusCode()).isEqualTo(409);
    assertThat(lotCount()).isEqualTo(1);
  }

  @Test
  void cancelledEventRefusesLotChanges() throws Exception {
    String a = lotId(postLot(eventId, lot(sectorId, "a", "10", 100, 0, 10)));
    kit.jdbc.sql("UPDATE evento SET estado = 'CANCELADO'").update();

    assertThat(postLot(eventId, lot(sectorId, "b", "10", 10, 20, 30)).statusCode()).isEqualTo(409);
    assertThat(kit.delete("/organizador/eventos/" + eventId + "/lotes/" + a, token).statusCode())
        .isEqualTo(409);
    assertThat(kit.get("/organizador/eventos/" + eventId + "/lotes", token).statusCode())
        .isEqualTo(200);
  }

  // ---- access ----------------------------------------------------------------------------------

  @Test
  void anotherOrganizerAndLotsOfOtherEventsAreNotFound() throws Exception {
    String intruder = kit.token(UUID.randomUUID(), "ORGANIZADOR");
    String otherEvent = createEvent();
    defineMap(otherEvent, "Pista", 500);
    String path = "/organizador/eventos/" + eventId + "/lotes";
    String a = lotId(postLot(eventId, lot(sectorId, "a", "10", 100, 0, 10)));

    assertThat(kit.post(path, intruder, lot(sectorId, "x", "10", 1, 20, 30)).statusCode())
        .isEqualTo(404);
    assertThat(kit.get(path, intruder).statusCode()).isEqualTo(404);
    assertThat(kit.put(path + "/" + a, intruder, lot(sectorId, "x", "10", 1, 0, 10)).statusCode())
        .isEqualTo(404);
    assertThat(kit.delete(path + "/" + a, intruder).statusCode()).isEqualTo(404);
    // the owner's own event, but the lot belongs to another event of the owner
    assertThat(kit.delete("/organizador/eventos/" + otherEvent + "/lotes/" + a, token).statusCode())
        .isEqualTo(404);
    assertThat(lotCount()).isEqualTo(1);
  }

  @Test
  void tokenAndRoleAreRequired() throws Exception {
    String path = "/organizador/eventos/" + eventId + "/lotes";
    String body = lot(sectorId, "x", "10", 1, 0, 10);

    assertThat(kit.post(path, null, body).statusCode()).isEqualTo(401);
    assertThat(kit.post(path, kit.token(organizer, "CLIENTE"), body).statusCode()).isEqualTo(403);
    assertThat(kit.get(path, kit.token(organizer, "ADMIN")).statusCode()).isEqualTo(403);
  }

  // ---- map and lots ----------------------------------------------------------------------------

  @Test
  void theMapCannotShrinkBelowTheLotsNorDropSectorWithLots() throws Exception {
    postLot(eventId, lot(sectorId, "a", "10", 400, 0, 10));

    HttpResponse<String> shrink = putMap(eventId, "{\"setores\":[" + pista("Pista", 300) + "]}");
    HttpResponse<String> drop = putMap(eventId, "{\"setores\":[" + pista("Outro", 900) + "]}");

    assertThat(shrink.statusCode()).isEqualTo(409);
    assertThat(kit.body(shrink).path("codigo").asString()).isEqualTo("CAPACIDADE_ABAIXO_DOS_LOTES");
    assertThat(drop.statusCode()).isEqualTo(409);
    assertThat(kit.body(drop).path("codigo").asString()).isEqualTo("SETOR_COM_LOTES");
    assertThat(
            kit.body(kit.get("/organizador/eventos/" + eventId + "/mapa", token))
                .path("setores")
                .get(0)
                .path("capacidade")
                .asInt())
        .isEqualTo(500);
    assertThat(
            putMap(eventId, "{\"setores\":[" + pista("Pista", 400) + "," + pista("Novo", 10) + "]}")
                .statusCode())
        .isEqualTo(200);
  }

  @Test
  void sectorWithoutLotsCanBeRemoved() throws Exception {
    defineMap(eventId, "Pista", 500, "Camarote", 50);
    postLot(eventId, lot(sectorId, "a", "10", 100, 0, 10));

    assertThat(putMap(eventId, "{\"setores\":[" + pista("Pista", 500) + "]}").statusCode())
        .isEqualTo(200);
  }

  // ---- publication -----------------------------------------------------------------------------

  @Test
  void anEventWithImageDateMapAndLotIsPublishedAndTheMessageIsSent() throws Exception {
    postLot(eventId, lot(sectorId, "a", "10", 100, 0, 10));
    kit.jdbc
        .sql("UPDATE evento SET imagem_url = '/api/inventario/imagens/x.png' WHERE id = ?")
        .param(UUID.fromString(eventId))
        .update();

    HttpResponse<String> response =
        kit.post("/organizador/eventos/" + eventId + "/publicar", token, "");

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(kit.body(response).path("estado").asString()).isEqualTo("PUBLICADO");
    JsonNode payload =
        kit.json.readTree(kit.awaitMessage("inventario.eventos", eventId).value()).path("payload");
    assertThat(payload.path("setores").size()).isEqualTo(1);
    assertThat(payload.path("setores").get(0).path("capacidade").asInt()).isEqualTo(500);
  }

  @Test
  void removingTheOnlyLotBringsBackTheMissingLotPending() throws Exception {
    String a = lotId(postLot(eventId, lot(sectorId, "a", "10", 100, 0, 10)));
    kit.jdbc
        .sql("UPDATE evento SET imagem_url = '/api/inventario/imagens/x.png' WHERE id = ?")
        .param(UUID.fromString(eventId))
        .update();
    kit.delete("/organizador/eventos/" + eventId + "/lotes/" + a, token);

    HttpResponse<String> response =
        kit.post("/organizador/eventos/" + eventId + "/publicar", token, "");

    assertThat(response.statusCode()).isEqualTo(422);
    assertThat(kit.body(response).path("pendencias").valueStream().map(JsonNode::asString))
        .containsExactly("SEM_LOTE");
  }

  // ---- helpers ---------------------------------------------------------------------------------

  private String createEvent() throws Exception {
    String body =
        "{\"nome\":\"Show\",\"descricao\":\"d\",\"categoria\":\"MUSICA\",\"dataHora\":\"2099-12-31T20:00:00Z\","
            + "\"local\":\"Arena\",\"cidade\":\"POA\",\"aberturaVendasEm\":\"2099-01-01T00:00:00Z\"}";
    return kit.body(kit.post("/organizador/eventos", token, body)).path("id").asString();
  }

  /**
   * Defines a map of general admission sectors (name, capacity pairs) and returns the id of the
   * first.
   */
  private String defineMap(String event, Object... nameAndCapacity) throws Exception {
    StringBuilder sectors = new StringBuilder();
    for (int i = 0; i < nameAndCapacity.length; i += 2) {
      if (i > 0) {
        sectors.append(',');
      }
      sectors.append(pista((String) nameAndCapacity[i], (Integer) nameAndCapacity[i + 1]));
    }
    HttpResponse<String> response = putMap(event, "{\"setores\":[" + sectors + "]}");
    assertThat(response.statusCode()).isEqualTo(200);
    return kit.body(response).path("setores").get(0).path("id").asString();
  }

  private String sectorIdByName(String nome) {
    return kit.jdbc
        .sql("SELECT id FROM setor WHERE evento_id = ? AND nome = ?")
        .params(List.of(UUID.fromString(eventId), nome))
        .query(UUID.class)
        .single()
        .toString();
  }

  private HttpResponse<String> putMap(String event, String body) throws Exception {
    return kit.put("/organizador/eventos/" + event + "/mapa", token, body);
  }

  private HttpResponse<String> postLot(String event, String body) throws Exception {
    return kit.post("/organizador/eventos/" + event + "/lotes", token, body);
  }

  private String lotId(HttpResponse<String> response) {
    assertThat(response.statusCode()).isEqualTo(201);
    return kit.body(response).path("id").asString();
  }

  private List<String> situations() throws Exception {
    return kit.body(kit.get("/organizador/eventos/" + eventId + "/lotes", token))
        .path("lotes")
        .valueStream()
        .map(l -> l.path("situacao").asString())
        .toList();
  }

  private long lotCount() {
    return kit.jdbc.sql("SELECT count(*) FROM lote").query(Long.class).single();
  }

  private static String pista(String nome, int capacidade) {
    return "{\"nome\":\"" + nome + "\",\"tipo\":\"PISTA\",\"capacidade\":" + capacidade + "}";
  }

  /** A lot body with the period given in hours from now. */
  private static String lot(
      String setorId, String nome, String preco, int quantidade, int fromHours, int toHours) {
    Instant now = BASE;
    return "{\"setorId\":\""
        + setorId
        + "\",\"nome\":\""
        + nome
        + "\",\"preco\":"
        + preco
        + ",\"quantidade\":"
        + quantidade
        + ",\"inicioVenda\":\""
        + now.plusSeconds(fromHours * 3600L)
        + "\",\"fimVenda\":\""
        + now.plusSeconds(toHours * 3600L)
        + "\"}";
  }
}
