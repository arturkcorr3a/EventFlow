package br.pucrs.eventflow.inventario;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.inventario.application.ComposicaoEvento;
import br.pucrs.eventflow.inventario.application.EventoService;
import br.pucrs.eventflow.inventario.domain.Composicao;
import br.pucrs.eventflow.inventario.domain.SetorResumo;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the eventos, imagem-evento and outbox-inventario specs, over HTTP with real signed
 * tokens, a real PostgreSQL and a real Kafka. The test plays Keycloak: it serves a JWKS with its
 * own key.
 */
@Testcontainers
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class EventoApiIT {

  private static final String ISSUER = "http://localhost:8180/realms/eventflow";
  private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

  @Container
  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka:4.3.2"));

  /**
   * What the provisional ComposicaoEvento hides: tests decide whether the event has map and lot.
   */
  @TestConfiguration
  static class Composition {
    static volatile Composicao current = new Composicao(List.of(), false);

    @Bean
    @Primary
    ComposicaoEvento composicaoDeTeste() {
      return eventoId -> current;
    }
  }

  private static RSAKey realmKey;
  private static HttpServer jwksServer;
  private static ConfigurableApplicationContext service;
  private static JdbcClient jdbc;
  private static Path imagesDir;
  private static String base;

  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();
  private final UUID organizer = UUID.randomUUID();

  @BeforeAll
  static void start() throws Exception {
    realmKey = new RSAKeyGenerator(2048).keyID("realm-key").generate();
    byte[] jwks = new JWKSet(realmKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    jwksServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    jwksServer.createContext(
        "/certs",
        exchange -> {
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, jwks.length);
          exchange.getResponseBody().write(jwks);
          exchange.close();
        });
    jwksServer.start();
    imagesDir = Files.createTempDirectory("inventario-imagens");

    service =
        new SpringApplicationBuilder(InventarioApplication.class, Composition.class)
            .run(
                "--DB_URL=" + PG.getJdbcUrl(),
                "--DB_USER=" + PG.getUsername(),
                "--DB_PASSWORD=" + PG.getPassword(),
                "--PORT=0",
                "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                "--KEYCLOAK_JWK_SET_URI=http://localhost:"
                    + jwksServer.getAddress().getPort()
                    + "/certs",
                "--KAFKA_BOOTSTRAP_SERVERS=" + KAFKA.getBootstrapServers(),
                "--REDIS_HOST=localhost",
                "--REDIS_PORT=1",
                "--IMAGENS_DIR=" + imagesDir,
                "--outbox.relay.interval-ms=200");
    jdbc = service.getBean(JdbcClient.class);
    base = "http://localhost:" + service.getEnvironment().getProperty("local.server.port");
  }

  @AfterAll
  static void stop() {
    service.close();
    jwksServer.stop(0);
  }

  @BeforeEach
  void clean() {
    jdbc.sql("DELETE FROM outbox").update();
    jdbc.sql("DELETE FROM evento").update();
    Composition.current = new Composicao(List.of(), false);
  }

  // ---- creation, validation and edition -------------------------------------------------------

  @Test
  void organizerCreatesADraftOwnedByTheTokenSubject() throws Exception {
    HttpResponse<String> response = post("/organizador/eventos", organizerToken(), body("Show"));

    assertThat(response.statusCode()).isEqualTo(201);
    JsonNode e = json.readTree(response.body());
    assertThat(e.path("estado").asString()).isEqualTo("RASCUNHO");
    assertThat(e.path("imagemUrl").isNull()).isTrue();
    assertThat(
            jdbc.sql("SELECT organizador_usuario_id FROM evento WHERE id = ?")
                .param(UUID.fromString(e.path("id").asString()))
                .query(UUID.class)
                .single())
        .isEqualTo(organizer);
  }

  @Test
  void ownerInTheBodyIsIgnored() throws Exception {
    String withOwner =
        body("Show").replace("{", "{\"organizadorUsuarioId\":\"" + UUID.randomUUID() + "\",");

    JsonNode e = json.readTree(post("/organizador/eventos", organizerToken(), withOwner).body());

    assertThat(
            jdbc.sql("SELECT organizador_usuario_id FROM evento WHERE id = ?")
                .param(UUID.fromString(e.path("id").asString()))
                .query(UUID.class)
                .single())
        .isEqualTo(organizer);
  }

  @Test
  void missingFieldIsABadRequestNamingTheFieldAndStoresNothing() throws Exception {
    HttpResponse<String> response =
        post(
            "/organizador/eventos",
            organizerToken(),
            body("Show").replace("\"nome\":\"Show\",", ""));

    assertThat(response.statusCode()).isEqualTo(400);
    JsonNode error = json.readTree(response.body());
    assertThat(error.path("codigo").asString()).isEqualTo("EVENTO_INVALIDO");
    assertThat(error.path("campos").get(0).asString()).isEqualTo("nome");
    assertThat(count()).isZero();
  }

  @Test
  void salesOpeningAfterTheEventIsABadRequest() throws Exception {
    String invalid =
        body("Show")
            .replace(
                "\"aberturaVendasEm\":\"" + opening() + "\"",
                "\"aberturaVendasEm\":\"2100-01-01T00:00:00Z\"");

    HttpResponse<String> response = post("/organizador/eventos", organizerToken(), invalid);

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.body()).contains("aberturaVendasEm");
  }

  @Test
  void malformedJsonIsABadRequestWithoutInternals() throws Exception {
    HttpResponse<String> response = post("/organizador/eventos", organizerToken(), "{not json");

    assertThat(response.statusCode()).isEqualTo(400);
    assertThat(response.body()).doesNotContain("Exception").doesNotContain("at br.");
  }

  @Test
  void draftIsEditedButPublishedEventIsNot() throws Exception {
    String id = createDraft(organizerToken());

    HttpResponse<String> edited =
        put("/organizador/eventos/" + id, organizerToken(), body("Novo nome"));
    assertThat(edited.statusCode()).isEqualTo(200);
    assertThat(json.readTree(edited.body()).path("nome").asString()).isEqualTo("Novo nome");

    publishable(id);
    assertThat(post("/organizador/eventos/" + id + "/publicar", organizerToken(), "").statusCode())
        .isEqualTo(200);

    assertThat(put("/organizador/eventos/" + id, organizerToken(), body("Outro")).statusCode())
        .isEqualTo(409);
    assertThat(stateOf(id)).isEqualTo("PUBLICADO");
    assertThat(nameOf(id)).isEqualTo("Novo nome");
  }

  // ---- states ---------------------------------------------------------------------------------

  @Test
  void stateMachineOverHttp() throws Exception {
    String id = createDraft(organizerToken());
    assertThat(post("/organizador/eventos/" + id + "/encerrar", organizerToken(), "").statusCode())
        .isEqualTo(409);
    publishable(id);
    assertThat(post("/organizador/eventos/" + id + "/publicar", organizerToken(), "").statusCode())
        .isEqualTo(200);
    assertThat(post("/organizador/eventos/" + id + "/publicar", organizerToken(), "").statusCode())
        .isEqualTo(409);
    assertThat(post("/organizador/eventos/" + id + "/encerrar", organizerToken(), "").statusCode())
        .isEqualTo(200);
    assertThat(post("/organizador/eventos/" + id + "/cancelar", organizerToken(), "").statusCode())
        .isEqualTo(409);
    assertThat(stateOf(id)).isEqualTo("ENCERRADO");

    String cancelled = createDraft(organizerToken());
    assertThat(
            post("/organizador/eventos/" + cancelled + "/cancelar", organizerToken(), "")
                .statusCode())
        .isEqualTo(200);
    assertThat(
            post("/organizador/eventos/" + cancelled + "/publicar", organizerToken(), "")
                .statusCode())
        .isEqualTo(409);
    assertThat(stateOf(cancelled)).isEqualTo("CANCELADO");
  }

  // ---- ownership, pagination, authorization ---------------------------------------------------

  @Test
  void anotherOrganizerSeesNotFoundAndChangesNothing() throws Exception {
    String id = createDraft(organizerToken());
    String other = token(UUID.randomUUID(), List.of("ORGANIZADOR"));

    assertThat(get("/organizador/eventos/" + id, other).statusCode()).isEqualTo(404);
    assertThat(put("/organizador/eventos/" + id, other, body("Roubado")).statusCode())
        .isEqualTo(404);
    assertThat(post("/organizador/eventos/" + id + "/cancelar", other, "").statusCode())
        .isEqualTo(404);
    assertThat(put("/organizador/eventos/" + id + "/imagem", other, "x").statusCode())
        .isIn(404, 415);
    assertThat(nameOf(id)).isEqualTo("Show");
    assertThat(stateOf(id)).isEqualTo("RASCUNHO");
    // Same answer as for an event that does not exist.
    assertThat(get("/organizador/eventos/" + UUID.randomUUID(), other).body())
        .isEqualTo(get("/organizador/eventos/" + id, other).body());
  }

  @Test
  void listShowsOnlyTheCallersEventsAnyStateAndPaginates() throws Exception {
    String mine = organizerToken();
    for (int i = 0; i < 25; i++) {
      createDraft(mine);
    }
    createDraft(token(UUID.randomUUID(), List.of("ORGANIZADOR")));
    String cancelled = createDraft(mine);
    post("/organizador/eventos/" + cancelled + "/cancelar", mine, "");

    JsonNode page = json.readTree(get("/organizador/eventos?size=10&page=0", mine).body());
    JsonNode last = json.readTree(get("/organizador/eventos?size=10&page=2", mine).body());

    assertThat(page.path("itens").size()).isEqualTo(10);
    assertThat(page.path("total").asInt()).isEqualTo(26);
    assertThat(page.path("totalPages").asInt()).isEqualTo(3);
    assertThat(last.path("itens").size()).isEqualTo(6);
    assertThat(get("/organizador/eventos?size=101", mine).statusCode()).isEqualTo(400);
    assertThat(get("/organizador/eventos?page=-1", mine).statusCode()).isEqualTo(400);
  }

  @Test
  void withoutTokenIsUnauthorizedAndStoresNothing() throws Exception {
    assertThat(post("/organizador/eventos", null, body("Show")).statusCode()).isEqualTo(401);
    assertThat(count()).isZero();
  }

  @Test
  void clienteAdminAndOperadorAreForbidden() throws Exception {
    for (String role : List.of("CLIENTE", "ADMIN", "OPERADOR")) {
      String token = token(UUID.randomUUID(), List.of(role));
      assertThat(post("/organizador/eventos", token, body("Show")).statusCode())
          .as(role)
          .isEqualTo(403);
    }
    assertThat(
            post("/organizador/eventos", token(UUID.randomUUID(), List.of()), body("Show"))
                .statusCode())
        .isEqualTo(403);
    assertThat(count()).isZero();
  }

  @Test
  void expiredOtherKeyAndOtherIssuerTokensAreUnauthorized() throws Exception {
    Instant past = Instant.now().minus(Duration.ofMinutes(10));
    String expired =
        sign(
            new JWTClaimsSet.Builder(claims(organizer, List.of("ORGANIZADOR")))
                .issueTime(Date.from(past))
                .expirationTime(Date.from(past.plus(Duration.ofMinutes(5))))
                .build(),
            realmKey);
    RSAKey otherKey = new RSAKeyGenerator(2048).keyID("realm-key").generate();
    String otherSignature = sign(claims(organizer, List.of("ORGANIZADOR")), otherKey);
    String otherIssuer =
        sign(
            new JWTClaimsSet.Builder(claims(organizer, List.of("ORGANIZADOR")))
                .issuer("http://evil.example/realms/eventflow")
                .build(),
            realmKey);

    for (String token : List.of(expired, otherSignature, otherIssuer)) {
      assertThat(post("/organizador/eventos", token, body("Show")).statusCode()).isEqualTo(401);
    }
    assertThat(count()).isZero();
  }

  // ---- publication ----------------------------------------------------------------------------

  @Test
  void publishWithoutMapAndLotIsUnprocessableAndWritesNoMessage() throws Exception {
    String id = createDraft(organizerToken());
    upload(id, organizerToken(), PNG, "a.png");

    HttpResponse<String> response =
        post("/organizador/eventos/" + id + "/publicar", organizerToken(), "");

    assertThat(response.statusCode()).isEqualTo(422);
    JsonNode pendencias = json.readTree(response.body()).path("pendencias");
    assertThat(pendencias.valueStream().map(JsonNode::asString))
        .containsExactly("SEM_MAPA", "SEM_LOTE");
    assertThat(stateOf(id)).isEqualTo("RASCUNHO");
    assertThat(outboxCount()).isZero();
  }

  @Test
  void publishWithoutImageListsEveryMissingCondition() throws Exception {
    String id = createDraft(organizerToken());

    JsonNode pendencias =
        json.readTree(post("/organizador/eventos/" + id + "/publicar", organizerToken(), "").body())
            .path("pendencias");

    assertThat(pendencias.valueStream().map(JsonNode::asString))
        .containsExactly("SEM_IMAGEM", "SEM_MAPA", "SEM_LOTE");
  }

  @Test
  void publishWritesStateAndOutboxRowTogetherAndKafkaGetsTheMessage() throws Exception {
    String id = createDraft(organizerToken());
    publishable(id);

    assertThat(post("/organizador/eventos/" + id + "/publicar", organizerToken(), "").statusCode())
        .isEqualTo(200);

    Map<String, Object> row =
        jdbc.sql("SELECT * FROM outbox WHERE agregado_id = ?")
            .param(UUID.fromString(id))
            .query()
            .singleRow();
    assertThat(row.get("tipo_evento")).isEqualTo("event.published");
    assertThat(row.get("agregado_tipo")).isEqualTo("EVENTO");

    ConsumerRecord<String, String> message = awaitMessage(id);
    JsonNode envelope = json.readTree(message.value());
    assertThat(message.key()).isEqualTo(id);
    assertThat(envelope.path("eventId").asString()).isEqualTo(row.get("id").toString());
    assertThat(envelope.path("eventType").asString()).isEqualTo("event.published");
    assertThat(envelope.path("source").asString()).isEqualTo("inventario");
    JsonNode payload = envelope.path("payload");
    assertThat(payload.path("eventoId").asString()).isEqualTo(id);
    assertThat(payload.path("organizadorUsuarioId").asString()).isEqualTo(organizer.toString());
    assertThat(payload.path("setores").size()).isEqualTo(2);
    assertThat(payload.path("setores").get(0).path("tipo").asString()).isEqualTo("PISTA");
    // Published by the relay: the row is marked once the broker confirmed it.
    long deadline = System.currentTimeMillis() + 10_000;
    while (publishedAt(id) == null && System.currentTimeMillis() < deadline) {
      Thread.sleep(100);
    }
    assertThat(publishedAt(id)).isNotNull();
  }

  private java.sql.Timestamp publishedAt(String id) {
    return jdbc.sql("SELECT publicado_em FROM outbox WHERE agregado_id = ?")
        .param(UUID.fromString(id))
        .query(java.sql.Timestamp.class)
        .single();
  }

  @Test
  void failureWritingTheOutboxRowLeavesTheEventAsADraft() throws Exception {
    String id = createDraft(organizerToken());
    publishable(id);
    jdbc.sql("ALTER TABLE outbox RENAME TO outbox_off").update();
    try {
      HttpResponse<String> response =
          post("/organizador/eventos/" + id + "/publicar", organizerToken(), "");

      assertThat(response.statusCode()).isEqualTo(500);
      assertThat(response.body()).doesNotContain("outbox");
    } finally {
      jdbc.sql("ALTER TABLE outbox_off RENAME TO outbox").update();
    }
    assertThat(stateOf(id)).isEqualTo("RASCUNHO");
    assertThat(outboxCount()).isZero();
  }

  @Test
  void cancelAndCloseWriteNoMessage() throws Exception {
    String published = createDraft(organizerToken());
    publishable(published);
    post("/organizador/eventos/" + published + "/publicar", organizerToken(), "");
    long afterPublish = outboxCount();
    post("/organizador/eventos/" + published + "/encerrar", organizerToken(), "");
    String draft = createDraft(organizerToken());
    post("/organizador/eventos/" + draft + "/cancelar", organizerToken(), "");

    assertThat(outboxCount()).isEqualTo(afterPublish).isEqualTo(1);
  }

  @Test
  void twoSimultaneousPublicationsWriteASingleRow() throws Exception {
    String id = createDraft(organizerToken());
    publishable(id);
    EventoService events = service.getBean(EventoService.class);
    UUID eventId = UUID.fromString(id);

    CompletableFuture<Boolean> a = CompletableFuture.supplyAsync(() -> tryPublish(events, eventId));
    CompletableFuture<Boolean> b = CompletableFuture.supplyAsync(() -> tryPublish(events, eventId));

    assertThat(List.of(a.get(), b.get())).containsExactlyInAnyOrder(true, false);
    assertThat(outboxCount()).isEqualTo(1);
  }

  private boolean tryPublish(EventoService events, UUID eventId) {
    try {
      events.publicar(organizer, eventId);
      return true;
    } catch (RuntimeException e) {
      return false;
    }
  }

  // ---- public catalog -------------------------------------------------------------------------

  @Test
  void catalogShowsOnlyPublishedEventsWithoutTokenAndWithoutOwner() throws Exception {
    String published = createDraft(organizerToken());
    publishable(published);
    post("/organizador/eventos/" + published + "/publicar", organizerToken(), "");
    String cancelled = createDraft(organizerToken());
    post("/organizador/eventos/" + cancelled + "/cancelar", organizerToken(), "");
    String closed = createDraft(organizerToken());
    publishable(closed);
    post("/organizador/eventos/" + closed + "/publicar", organizerToken(), "");
    post("/organizador/eventos/" + closed + "/encerrar", organizerToken(), "");

    String draft = createDraft(organizerToken());

    HttpResponse<String> response = get("/catalogo/eventos", null);

    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode page = json.readTree(response.body());
    assertThat(page.path("total").asInt()).isEqualTo(1);
    assertThat(page.path("itens").get(0).path("id").asString()).isEqualTo(published);
    assertThat(response.body()).doesNotContain("organizadorUsuarioId").doesNotContain(draft);
  }

  // ---- image ----------------------------------------------------------------------------------

  @Test
  void validImageIsStoredAndServedPublicly() throws Exception {
    String id = createDraft(organizerToken());

    HttpResponse<String> response = upload(id, organizerToken(), PNG, "foto.png");

    assertThat(response.statusCode()).isEqualTo(200);
    String url = json.readTree(response.body()).path("imagemUrl").asString();
    assertThat(url).startsWith("/api/inventario/imagens/").endsWith(".png");
    HttpResponse<byte[]> image =
        http.send(
            HttpRequest.newBuilder(URI.create(base + url)).build(),
            HttpResponse.BodyHandlers.ofByteArray());
    assertThat(image.statusCode()).isEqualTo(200);
    assertThat(image.body()).isEqualTo(PNG);
    assertThat(image.headers().firstValue("Content-Type")).hasValue("image/png");
    assertThat(image.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
    assertThat(image.headers().firstValue("Cache-Control").orElse("")).contains("immutable");
  }

  @Test
  void nonImageNamedPngIsUnsupportedAndKeepsTheCurrentImage() throws Exception {
    String id = createDraft(organizerToken());
    upload(id, organizerToken(), PNG, "a.png");
    String before = imageOf(id);

    HttpResponse<String> response =
        upload(id, organizerToken(), "texto qualquer".getBytes(StandardCharsets.UTF_8), "foto.png");

    assertThat(response.statusCode()).isEqualTo(415);
    assertThat(imageOf(id)).isEqualTo(before);
  }

  @Test
  void imageOver2MiBIsTooLargeAndKeepsTheCurrentImage() throws Exception {
    String id = createDraft(organizerToken());
    upload(id, organizerToken(), PNG, "a.png");
    String before = imageOf(id);
    byte[] big = new byte[2 * 1024 * 1024 + 1];
    System.arraycopy(PNG, 0, big, 0, PNG.length);

    HttpResponse<String> response = upload(id, organizerToken(), big, "big.png");

    assertThat(response.statusCode()).isEqualTo(413);
    assertThat(imageOf(id)).isEqualTo(before);
  }

  @Test
  void replacementServesTheNewImageAndDropsTheOldOne() throws Exception {
    String id = createDraft(organizerToken());
    upload(id, organizerToken(), PNG, "a.png");
    String first = imageOf(id);
    byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 9};

    upload(id, organizerToken(), jpeg, "b.jpg");

    String second = imageOf(id);
    assertThat(second).isNotEqualTo(first).endsWith(".jpg");
    assertThat(get(second.replace("/api/inventario", ""), null).statusCode()).isEqualTo(200);
    assertThat(get(first.replace("/api/inventario", ""), null).statusCode()).isEqualTo(404);
  }

  @Test
  void clientFileNameIsIgnoredAndNothingIsWrittenOutsideTheDirectory() throws Exception {
    String id = createDraft(organizerToken());

    upload(id, organizerToken(), PNG, "../../etc/passwd.png");

    try (Stream<Path> files = Files.list(imagesDir)) {
      assertThat(files.map(p -> p.getFileName().toString()))
          .allMatch(name -> name.matches("[0-9a-f-]{36}\\.(png|jpg|webp)"));
    }
    assertThat(Files.exists(imagesDir.getParent().resolve("etc"))).isFalse();
  }

  @Test
  void imageOfAPublishedEventIsConflict() throws Exception {
    String id = createDraft(organizerToken());
    publishable(id);
    post("/organizador/eventos/" + id + "/publicar", organizerToken(), "");

    assertThat(upload(id, organizerToken(), PNG, "a.png").statusCode()).isEqualTo(409);
  }

  @Test
  void unknownOrMalformedImageNamesAreNotServed() throws Exception {
    assertThat(get("/imagens/00000000-0000-0000-0000-000000000000.png", null).statusCode())
        .isEqualTo(404);
    assertThat(get("/imagens/nome-livre.png", null).statusCode()).isEqualTo(404);
    assertThat(get("/imagens/..%2F..%2Fetc%2Fpasswd", null).statusCode()).isNotEqualTo(200);
  }

  // ---- helpers --------------------------------------------------------------------------------

  private void publishable(String id) throws Exception {
    upload(id, organizerToken(), PNG, "a.png");
    Composition.current =
        new Composicao(
            List.of(
                new SetorResumo(UUID.randomUUID(), "Pista", "PISTA", 500),
                new SetorResumo(UUID.randomUUID(), "Camarote", "NUMERADO", 40)),
            true);
  }

  private String createDraft(String token) throws Exception {
    return json.readTree(post("/organizador/eventos", token, body("Show")).body())
        .path("id")
        .asString();
  }

  private String body(String nome) {
    return "{\"nome\":\""
        + nome
        + "\",\"descricao\":\"Descricao\",\"categoria\":\"MUSICA\","
        + "\"dataHora\":\"2099-12-31T20:00:00Z\",\"local\":\"Arena\",\"cidade\":\"Porto Alegre\","
        + "\"aberturaVendasEm\":\""
        + opening()
        + "\"}";
  }

  private static String opening() {
    return "2026-01-01T00:00:00Z";
  }

  private long count() {
    return jdbc.sql("SELECT count(*) FROM evento").query(Long.class).single();
  }

  private long outboxCount() {
    return jdbc.sql("SELECT count(*) FROM outbox").query(Long.class).single();
  }

  private String stateOf(String id) {
    return jdbc.sql("SELECT estado FROM evento WHERE id = ?")
        .param(UUID.fromString(id))
        .query(String.class)
        .single();
  }

  private String nameOf(String id) {
    return jdbc.sql("SELECT nome FROM evento WHERE id = ?")
        .param(UUID.fromString(id))
        .query(String.class)
        .single();
  }

  private String imageOf(String id) {
    return jdbc.sql("SELECT imagem_url FROM evento WHERE id = ?")
        .param(UUID.fromString(id))
        .query(String.class)
        .single();
  }

  private ConsumerRecord<String, String> awaitMessage(String key) {
    try (KafkaConsumer<String, String> consumer =
        new KafkaConsumer<>(
            Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "it-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                "earliest"),
            new StringDeserializer(),
            new StringDeserializer())) {
      consumer.subscribe(List.of("inventario.eventos"));
      long deadline = System.currentTimeMillis() + 30_000;
      while (System.currentTimeMillis() < deadline) {
        for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
          if (key.equals(record.key())) {
            return record;
          }
        }
      }
    }
    throw new AssertionError("No message with key " + key + " on inventario.eventos");
  }

  private HttpResponse<String> get(String path, String token) throws Exception {
    return send(builder(path, token).GET().build());
  }

  private HttpResponse<String> post(String path, String token, String body) throws Exception {
    return send(
        builder(path, token)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(body))
            .build());
  }

  private HttpResponse<String> put(String path, String token, String body) throws Exception {
    return send(
        builder(path, token)
            .header("Content-Type", "application/json")
            .PUT(BodyPublishers.ofString(body))
            .build());
  }

  private HttpResponse<String> upload(String id, String token, byte[] content, String fileName)
      throws Exception {
    String boundary = "----it" + UUID.randomUUID();
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write(
        ("--"
                + boundary
                + "\r\nContent-Disposition: form-data; name=\"arquivo\"; filename=\""
                + fileName
                + "\"\r\nContent-Type: application/octet-stream\r\n\r\n")
            .getBytes(StandardCharsets.UTF_8));
    out.write(content);
    out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
    return send(
        builder("/organizador/eventos/" + id + "/imagem", token)
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .PUT(BodyPublishers.ofByteArray(out.toByteArray()))
            .build());
  }

  private HttpRequest.Builder builder(String path, String token) {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + "/api/inventario" + path));
    if (token != null) {
      b.header("Authorization", "Bearer " + token);
    }
    return b;
  }

  private HttpResponse<String> send(HttpRequest request) throws Exception {
    try {
      return http.send(request, HttpResponse.BodyHandlers.ofString());
    } catch (java.io.IOException e) {
      throw new ExecutionException(e);
    }
  }

  private String organizerToken() throws Exception {
    return token(organizer, List.of("ORGANIZADOR"));
  }

  private static String token(UUID sub, List<String> roles) throws Exception {
    return sign(claims(sub, roles), realmKey);
  }

  private static JWTClaimsSet claims(UUID sub, List<String> roles) {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(sub.toString())
        .claim("realm_access", Map.of("roles", roles))
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
        .build();
  }

  private static String sign(JWTClaimsSet claims, RSAKey key) throws Exception {
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(key));
    return jwt.serialize();
  }
}
