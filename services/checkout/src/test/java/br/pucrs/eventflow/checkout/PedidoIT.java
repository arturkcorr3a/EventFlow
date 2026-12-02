package br.pucrs.eventflow.checkout;

import static org.assertj.core.api.Assertions.assertThat;

import br.pucrs.eventflow.checkout.application.PedidoService;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scenarios of the pedido-estados spec (US-27) over HTTP and against a real PostgreSQL. The test
 * plays Keycloak (a JWKS with its own key) and the Inventário (an HTTP server answering the
 * reservation and catalog routes that each test registers), and owns the clock of the service.
 * Transitions that later stories trigger (payment, expiration) go through the {@link PedidoService}
 * bean, as those stories will.
 */
@ExtendWith(OutputCaptureExtension.class)
@SuppressWarnings("checkstyle:AbbreviationAsWordInName") // IT suffix required by Failsafe
class PedidoIT {

  static final String ISSUER = "http://localhost:8180/realms/eventflow";
  static final String PEDIDOS = "/api/checkout/pedidos";

  static final PostgreSQLContainer PG =
      new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));
  static final MutableClock CLOCK = new MutableClock(Instant.now().truncatedTo(ChronoUnit.MICROS));
  static final Map<String, FakeResponse> INVENTARIO_ROUTES = new ConcurrentHashMap<>();
  static final Map<String, String> INVENTARIO_AUTHORIZATION = new ConcurrentHashMap<>();

  static final RSAKey REALM_KEY;
  static final HttpServer JWKS;
  static final HttpServer INVENTARIO;
  static final ConfigurableApplicationContext SERVICE;
  static final JdbcClient JDBC;
  static final PedidoService PEDIDO_SERVICE;

  static final HttpClient HTTP = HttpClient.newHttpClient();
  static final JsonMapper JSON = JsonMapper.builder().build();

  static {
    try {
      PG.start();
      REALM_KEY = new RSAKeyGenerator(2048).keyID("realm-key").generate();
      JWKS = jwksServer(REALM_KEY);
      INVENTARIO = inventarioServer();
      SERVICE =
          new SpringApplicationBuilder(CheckoutApplication.class)
              .initializers(context -> context.getBeanFactory().registerSingleton("clock", CLOCK))
              .run(
                  "--DB_URL=" + PG.getJdbcUrl(),
                  "--DB_USER=" + PG.getUsername(),
                  "--DB_PASSWORD=" + PG.getPassword(),
                  "--PORT=0",
                  "--KEYCLOAK_ISSUER_URI=" + ISSUER,
                  "--KEYCLOAK_JWK_SET_URI=http://localhost:"
                      + JWKS.getAddress().getPort()
                      + "/certs",
                  // For the outbox relay of US-31, which these tests keep off: they read the
                  // outbox table itself.
                  "--KAFKA_BOOTSTRAP_SERVERS=localhost:9094",
                  "--outbox.relay.enabled=false",
                  "--INVENTARIO_URL=http://localhost:" + INVENTARIO.getAddress().getPort());
      JDBC = SERVICE.getBean(JdbcClient.class);
      PEDIDO_SERVICE = SERVICE.getBean(PedidoService.class);
    } catch (Exception e) {
      throw new ExceptionInInitializerError(e);
    }
  }

  @AfterAll
  static void stop() {
    SERVICE.close();
    JWKS.stop(0);
    INVENTARIO.stop(0);
    PG.stop();
  }

  // ---------------------------------------------------------------- creation

  @Test
  void orderIsCreatedFromAnActiveReservation() throws Exception {
    UUID cliente = UUID.randomUUID();
    Reserva reserva = reservaNoInventario("ATIVA", Duration.ofMinutes(10));
    String token = token(cliente);

    HttpResponse<String> response = post(PEDIDOS, body(reserva.id()), token);

    assertThat(response.statusCode()).isEqualTo(201);
    JsonNode pedido = json(response);
    UUID pedidoId = UUID.fromString(pedido.path("id").asString());
    assertThat(response.headers().firstValue("Location")).hasValue(PEDIDOS + "/" + pedidoId);
    assertThat(pedido.path("estado").asString()).isEqualTo("RESERVADO");
    assertThat(pedido.path("reservaId").asString()).isEqualTo(reserva.id().toString());
    assertThat(pedido.path("valorTotal").decimalValue()).isEqualByComparingTo("370.00");
    assertThat(Instant.parse(pedido.path("expiraEm").asString())).isEqualTo(reserva.expiraEm());
    assertThat(pedido.path("itens")).hasSize(2);
    assertThat(pedido.path("historico")).hasSize(1);
    assertThat(pedido.path("historico").get(0).path("estadoOrigem").asString()).isEqualTo("CRIADO");
    // The reservation was read with the customer's own token.
    assertThat(INVENTARIO_AUTHORIZATION.get("/api/inventario/reservas/" + reserva.id()))
        .isEqualTo("Bearer " + token);

    assertThat(historico(pedidoId))
        .containsExactly(new Linha("CRIADO", "RESERVADO", true, "RESERVA_CONFIRMADA"));
    List<Mensagem> outbox = outbox(pedidoId);
    assertThat(outbox).hasSize(1);
    assertThat(outbox.get(0).tipo()).isEqualTo("order.status-changed");
    assertThat(outbox.get(0).agregadoTipo()).isEqualTo("PEDIDO");
    assertThat(outbox.get(0).payload().path("estadoOrigem").asString()).isEqualTo("CRIADO");
    assertThat(outbox.get(0).payload().path("estadoDestino").asString()).isEqualTo("RESERVADO");
    assertThat(outbox.get(0).payload().path("motivo").asString()).isEqualTo("RESERVA_CONFIRMADA");
    assertThat(outbox.get(0).payload().path("clienteId").asString()).isEqualTo(cliente.toString());
  }

  @Test
  void orderKeepsTheCopiesForTheEmissao() throws Exception {
    UUID cliente = UUID.randomUUID();
    Reserva reserva = reservaNoInventario("ATIVA", Duration.ofMinutes(10));

    UUID pedidoId = criar(cliente, reserva);

    Map<String, Object> row =
        JDBC.sql(
                """
                SELECT cliente_id, cliente_nome, cliente_email, evento_id, evento_nome,
                       evento_data_hora, evento_local, expira_em, versao
                FROM pedido WHERE id = :id
                """)
            .param("id", pedidoId)
            .query()
            .singleRow();
    assertThat(row.get("cliente_id")).isEqualTo(cliente);
    assertThat(row.get("cliente_nome")).isEqualTo("Maria Silva");
    assertThat(row.get("cliente_email")).isEqualTo("maria@example.com");
    assertThat(row.get("evento_id")).isEqualTo(reserva.eventoId());
    assertThat(row.get("evento_nome")).isEqualTo("Festival de Verão");
    assertThat(row.get("evento_local")).isEqualTo("Arena Porto Alegre");
    assertThat(row.get("versao")).isEqualTo(0);
    List<Map<String, Object>> itens =
        JDBC.sql(
                """
                SELECT setor_nome, assento_id, assento_rotulo FROM item_pedido
                WHERE pedido_id = :id ORDER BY setor_nome
                """)
            .param("id", pedidoId)
            .query()
            .listOfRows();
    assertThat(itens)
        .extracting(item -> item.get("setor_nome"))
        .containsExactly("Cadeira", "Pista");
    assertThat(itens.get(0).get("assento_id")).isEqualTo(reserva.assentoId());
    assertThat(itens.get(1).get("assento_id")).isNull();
  }

  @Test
  void missingReservationIsNotFound() throws Exception {
    UUID reservaId = UUID.randomUUID();
    INVENTARIO_ROUTES.put(
        "/api/inventario/reservas/" + reservaId,
        new FakeResponse(404, "{\"codigo\":\"RESERVA_NAO_ENCONTRADA\"}"));

    HttpResponse<String> response = post(PEDIDOS, body(reservaId), token(UUID.randomUUID()));

    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(json(response).path("codigo").asString()).isEqualTo("RESERVA_NAO_ENCONTRADA");
    assertThat(pedidosDaReserva(reservaId)).isZero();
  }

  @Test
  void reservationOfAnotherUserIsForbidden() throws Exception {
    UUID reservaId = UUID.randomUUID();
    INVENTARIO_ROUTES.put(
        "/api/inventario/reservas/" + reservaId,
        new FakeResponse(403, "{\"codigo\":\"RESERVA_DE_OUTRO_USUARIO\"}"));

    HttpResponse<String> response = post(PEDIDOS, body(reservaId), token(UUID.randomUUID()));

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(json(response).path("codigo").asString()).isEqualTo("RESERVA_DE_OUTRO_USUARIO");
    assertThat(pedidosDaReserva(reservaId)).isZero();
  }

  @Test
  void closedOrOverdueReservationIsUnavailable() throws Exception {
    List<Reserva> reservas = new ArrayList<>();
    for (String estado : List.of("EXPIRADA", "CANCELADA", "CONFIRMADA")) {
      reservas.add(reservaNoInventario(estado, Duration.ofMinutes(10)));
    }
    reservas.add(reservaNoInventario("ATIVA", Duration.ofSeconds(-1)));

    for (Reserva reserva : reservas) {
      HttpResponse<String> response = post(PEDIDOS, body(reserva.id()), token(UUID.randomUUID()));

      assertThat(response.statusCode()).as(reserva.estado()).isEqualTo(409);
      assertThat(json(response).path("codigo").asString()).isEqualTo("RESERVA_INDISPONIVEL");
      assertThat(pedidosDaReserva(reserva.id())).isZero();
    }
  }

  @Test
  void secondOrderForTheSameReservationIsRefused() throws Exception {
    UUID cliente = UUID.randomUUID();
    Reserva reserva = reservaNoInventario("ATIVA", Duration.ofMinutes(10));
    criar(cliente, reserva);

    HttpResponse<String> response = post(PEDIDOS, body(reserva.id()), token(cliente));

    assertThat(response.statusCode()).isEqualTo(409);
    assertThat(json(response).path("codigo").asString()).isEqualTo("PEDIDO_JA_EXISTE");
    assertThat(pedidosDaReserva(reserva.id())).isEqualTo(1);
  }

  @Test
  void inventarioDownIsServiceUnavailable() throws Exception {
    UUID reservaId = UUID.randomUUID();
    INVENTARIO_ROUTES.put("/api/inventario/reservas/" + reservaId, new FakeResponse(500, "{}"));

    HttpResponse<String> response = post(PEDIDOS, body(reservaId), token(UUID.randomUUID()));

    assertThat(response.statusCode()).isEqualTo(503);
    assertThat(json(response).path("codigo").asString()).isEqualTo("INVENTARIO_INDISPONIVEL");
    assertThat(pedidosDaReserva(reservaId)).isZero();
  }

  @Test
  void bodyWithoutReservationIsBadRequest() throws Exception {
    String token = token(UUID.randomUUID());

    for (String body : List.of("{}", "{\"reservaId\":\"not-a-uuid\"}", "")) {
      assertThat(post(PEDIDOS, body, token).statusCode()).as(body).isEqualTo(400);
    }
  }

  @Test
  void withoutTokenIsUnauthorized() throws Exception {
    assertThat(post(PEDIDOS, body(UUID.randomUUID()), null).statusCode()).isEqualTo(401);
    assertThat(get(PEDIDOS + "/" + UUID.randomUUID(), null).statusCode()).isEqualTo(401);
  }

  @Test
  void tokenWithoutEmailIsUnauthorized() throws Exception {
    Reserva reserva = reservaNoInventario("ATIVA", Duration.ofMinutes(10));
    String token = sign(baseClaims(UUID.randomUUID()).claim("name", "Sem E-mail").build());

    assertThat(post(PEDIDOS, body(reserva.id()), token).statusCode()).isEqualTo(401);
    assertThat(pedidosDaReserva(reserva.id())).isZero();
  }

  // ---------------------------------------------------------------- reading

  @Test
  void ownerReadsTheOrderAndItsHistory() throws Exception {
    UUID cliente = UUID.randomUUID();
    UUID pedidoId = criar(cliente, reservaNoInventario("ATIVA", Duration.ofMinutes(10)));
    transicionar(pedidoId, MotivoTransicao.PAGAMENTO_INICIADO);
    // A rejected attempt is in the table but not in what the customer sees.
    transicionar(pedidoId, MotivoTransicao.RESERVA_CONFIRMADA);

    HttpResponse<String> response = get(PEDIDOS + "/" + pedidoId, token(cliente));

    assertThat(response.statusCode()).isEqualTo(200);
    JsonNode pedido = json(response);
    assertThat(pedido.path("estado").asString()).isEqualTo("AGUARDANDO");
    assertThat(pedido.path("evento").path("nome").asString()).isEqualTo("Festival de Verão");
    JsonNode historico = pedido.path("historico");
    assertThat(historico).hasSize(2);
    assertThat(historico.get(0).path("estadoDestino").asString()).isEqualTo("RESERVADO");
    assertThat(historico.get(1).path("estadoDestino").asString()).isEqualTo("AGUARDANDO");
    assertThat(historico.get(1).path("motivo").asString()).isEqualTo("PAGAMENTO_INICIADO");
    assertThat(historico.get(1).path("ocorridoEm").asString()).isNotBlank();
  }

  @Test
  void otherUserAndMissingOrderAreNotFound() throws Exception {
    UUID pedidoId = criar(UUID.randomUUID(), reservaNoInventario("ATIVA", Duration.ofMinutes(10)));

    HttpResponse<String> outro = get(PEDIDOS + "/" + pedidoId, token(UUID.randomUUID()));
    HttpResponse<String> inexistente =
        get(PEDIDOS + "/" + UUID.randomUUID(), token(UUID.randomUUID()));

    assertThat(outro.statusCode()).isEqualTo(404);
    assertThat(json(outro).path("codigo").asString()).isEqualTo("PEDIDO_NAO_ENCONTRADO");
    assertThat(inexistente.statusCode()).isEqualTo(404);
  }

  // ---------------------------------------------------------------- transitions

  @Test
  void fullCycleWithRefusalAndApprovalRecordsHistoryAndEvents() throws Exception {
    UUID pedidoId = criar(UUID.randomUUID(), reservaNoInventario("ATIVA", Duration.ofMinutes(10)));

    for (MotivoTransicao motivo :
        List.of(
            MotivoTransicao.PAGAMENTO_INICIADO,
            MotivoTransicao.PAGAMENTO_RECUSADO,
            MotivoTransicao.PAGAMENTO_INICIADO,
            MotivoTransicao.PAGAMENTO_APROVADO)) {
      assertThat(transicionar(pedidoId, motivo).aceita()).as(motivo.name()).isTrue();
    }

    assertThat(estado(pedidoId)).isEqualTo("PAGO");
    assertThat(versao(pedidoId)).isEqualTo(4);
    assertThat(historico(pedidoId))
        .containsExactly(
            new Linha("CRIADO", "RESERVADO", true, "RESERVA_CONFIRMADA"),
            new Linha("RESERVADO", "AGUARDANDO", true, "PAGAMENTO_INICIADO"),
            new Linha("AGUARDANDO", "RESERVADO", true, "PAGAMENTO_RECUSADO"),
            new Linha("RESERVADO", "AGUARDANDO", true, "PAGAMENTO_INICIADO"),
            new Linha("AGUARDANDO", "PAGO", true, "PAGAMENTO_APROVADO"));
    List<Mensagem> outbox = outbox(pedidoId);
    assertThat(outbox)
        .extracting(Mensagem::tipo)
        .containsExactly(
            "order.status-changed",
            "order.status-changed",
            "order.status-changed",
            "order.status-changed",
            "order.paid");
    JsonNode recusa = outbox.get(2).payload();
    assertThat(recusa.path("estadoOrigem").asString()).isEqualTo("AGUARDANDO");
    assertThat(recusa.path("estadoDestino").asString()).isEqualTo("RESERVADO");
    assertThat(recusa.path("motivo").asString()).isEqualTo("PAGAMENTO_RECUSADO");

    JsonNode pago = outbox.get(4).payload();
    Instant aprovadoEm = ultimaTransicao(pedidoId);
    assertThat(Instant.parse(pago.path("pagoEm").asString())).isEqualTo(aprovadoEm);
    assertThat(pago.path("pedidoId").asString()).isEqualTo(pedidoId.toString());
    assertThat(pago.path("clienteEmail").asString()).isEqualTo("maria@example.com");
    assertThat(pago.path("clienteNome").asString()).isEqualTo("Maria Silva");
    assertThat(pago.path("eventoNome").asString()).isEqualTo("Festival de Verão");
    assertThat(pago.path("eventoLocal").asString()).isEqualTo("Arena Porto Alegre");
    assertThat(pago.path("valorTotal").decimalValue()).isEqualByComparingTo("370.00");
    assertThat(pago.path("itens")).hasSize(2);
    assertThat(pago.has("estadoDestino")).isFalse();
  }

  @Test
  void expirationOfAReservedOrderWritesTheStatusChange() throws Exception {
    UUID pedidoId = criar(UUID.randomUUID(), reservaNoInventario("ATIVA", Duration.ofMinutes(10)));

    TransicaoPedido transicao = transicionar(pedidoId, MotivoTransicao.RESERVA_EXPIRADA);

    assertThat(transicao.aceita()).isTrue();
    assertThat(estado(pedidoId)).isEqualTo("EXPIRADO");
    Mensagem ultima = outbox(pedidoId).getLast();
    assertThat(ultima.tipo()).isEqualTo("order.status-changed");
    assertThat(ultima.payload().path("estadoDestino").asString()).isEqualTo("EXPIRADO");
    assertThat(ultima.payload().path("motivo").asString()).isEqualTo("RESERVA_EXPIRADA");
  }

  @Test
  void rejectedTransitionIsRecordedWithoutChangeNorEvent(CapturedOutput output) throws Exception {
    UUID pedidoId = criar(UUID.randomUUID(), reservaNoInventario("ATIVA", Duration.ofMinutes(10)));

    TransicaoPedido transicao = transicionar(pedidoId, MotivoTransicao.PAGAMENTO_APROVADO);

    assertThat(transicao.aceita()).isFalse();
    assertThat(estado(pedidoId)).isEqualTo("RESERVADO");
    assertThat(versao(pedidoId)).isZero();
    assertThat(historico(pedidoId).getLast())
        .isEqualTo(new Linha("RESERVADO", "PAGO", false, "PAGAMENTO_APROVADO"));
    assertThat(outbox(pedidoId)).hasSize(1);
    assertThat(output.getOut())
        .contains("Rejected transition of order " + pedidoId + " from RESERVADO to PAGO");
  }

  @Test
  void approvalAfterExpirationIsRejectedAndRecorded(CapturedOutput output) throws Exception {
    UUID pedidoId = criar(UUID.randomUUID(), reservaNoInventario("ATIVA", Duration.ofMinutes(10)));
    transicionar(pedidoId, MotivoTransicao.PAGAMENTO_INICIADO);
    transicionar(pedidoId, MotivoTransicao.RESERVA_EXPIRADA);
    int mensagens = outbox(pedidoId).size();

    TransicaoPedido transicao = transicionar(pedidoId, MotivoTransicao.PAGAMENTO_APROVADO);

    assertThat(transicao.aceita()).isFalse();
    assertThat(estado(pedidoId)).isEqualTo("EXPIRADO");
    assertThat(historico(pedidoId).getLast())
        .isEqualTo(new Linha("EXPIRADO", "PAGO", false, "PAGAMENTO_APROVADO"));
    assertThat(outbox(pedidoId)).hasSize(mensagens);
    assertThat(output.getOut()).contains("Rejected transition of order " + pedidoId);
  }

  @Test
  void refusalAfterTheDeadlineIsRejected() throws Exception {
    UUID pedidoId = criar(UUID.randomUUID(), reservaNoInventario("ATIVA", Duration.ofMinutes(10)));
    transicionar(pedidoId, MotivoTransicao.PAGAMENTO_INICIADO);
    CLOCK.advance(Duration.ofMinutes(11));

    TransicaoPedido transicao = transicionar(pedidoId, MotivoTransicao.PAGAMENTO_RECUSADO);

    assertThat(transicao.aceita()).isFalse();
    assertThat(estado(pedidoId)).isEqualTo("AGUARDANDO");
    assertThat(historico(pedidoId).getLast())
        .isEqualTo(new Linha("AGUARDANDO", "RESERVADO", false, "PAGAMENTO_RECUSADO"));
  }

  @Test
  void concurrentApprovalAndExpirationApplyOnlyOne() throws Exception {
    UUID pedidoId = criar(UUID.randomUUID(), reservaNoInventario("ATIVA", Duration.ofMinutes(10)));
    transicionar(pedidoId, MotivoTransicao.PAGAMENTO_INICIADO);
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Callable<TransicaoPedido>> tasks = new ArrayList<>();
      for (MotivoTransicao motivo :
          List.of(MotivoTransicao.PAGAMENTO_APROVADO, MotivoTransicao.RESERVA_EXPIRADA)) {
        tasks.add(
            () -> {
              start.await();
              return PEDIDO_SERVICE.transicionar(pedidoId, motivo);
            });
      }
      List<Future<TransicaoPedido>> futures = new ArrayList<>();
      for (Callable<TransicaoPedido> task : tasks) {
        futures.add(pool.submit(task));
      }
      start.countDown();
      List<TransicaoPedido> resultados = new ArrayList<>();
      for (Future<TransicaoPedido> future : futures) {
        resultados.add(future.get());
      }

      assertThat(resultados).filteredOn(TransicaoPedido::aceita).hasSize(1);
      TransicaoPedido rejeitada =
          resultados.stream().filter(transicao -> !transicao.aceita()).findFirst().orElseThrow();
      assertThat(rejeitada.origem().isFinal()).isTrue();
      assertThat(estado(pedidoId)).isIn("PAGO", "EXPIRADO");
      assertThat(historico(pedidoId)).filteredOn(linha -> !linha.aceita()).hasSize(1);
      assertThat(versao(pedidoId)).isEqualTo(2);
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  void migrationsCreateTheOrderTables() {
    List<String> versions =
        JDBC.sql("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank")
            .query(String.class)
            .list();

    assertThat(versions).contains("2", "3");
  }

  // ---------------------------------------------------------------- fixtures

  /** A reservation known to the fake Inventário, with its event in the catalog. */
  record Reserva(UUID id, UUID eventoId, String estado, Instant expiraEm, UUID assentoId) {}

  record FakeResponse(int status, String body) {}

  record Linha(String origem, String destino, boolean aceita, String motivo) {}

  record Mensagem(String agregadoTipo, String tipo, JsonNode payload) {}

  /**
   * Registers in the fake Inventário a reservation with a numbered seat (250.00) and a standing
   * place (120.00), valid for {@code validade} from now, and its event in the catalog.
   */
  static Reserva reservaNoInventario(String estado, Duration validade) {
    UUID reservaId = UUID.randomUUID();
    UUID eventoId = UUID.randomUUID();
    UUID setorNumerado = UUID.randomUUID();
    UUID setorPista = UUID.randomUUID();
    UUID assento = UUID.randomUUID();
    Instant criadaEm = CLOCK.instant();
    Instant expiraEm = criadaEm.plus(validade);
    INVENTARIO_ROUTES.put(
        "/api/inventario/reservas/" + reservaId,
        new FakeResponse(
            200,
            """
            {"id":"%s","eventoId":"%s","estado":"%s","criadaEm":"%s","expiraEm":"%s",
             "encerradaEm":null,"valorTotal":370.00,
             "itens":[{"setorId":"%s","loteId":"%s","assentoId":"%s","precoUnitario":250.00},
                      {"setorId":"%s","loteId":"%s","assentoId":null,"precoUnitario":120.00}]}
            """
                .formatted(
                    reservaId,
                    eventoId,
                    estado,
                    criadaEm,
                    expiraEm,
                    setorNumerado,
                    UUID.randomUUID(),
                    assento,
                    setorPista,
                    UUID.randomUUID())));
    INVENTARIO_ROUTES.put(
        "/api/inventario/catalogo/eventos/" + eventoId,
        new FakeResponse(
            200,
            """
            {"evento":{"id":"%s","nome":"Festival de Verão","descricao":"Festival",
                       "categoria":"Música","dataHora":"2027-01-15T22:00:00Z",
                       "local":"Arena Porto Alegre","cidade":"Porto Alegre","imagemUrl":null,
                       "aberturaVendasEm":"2026-11-01T12:00:00Z"},
             "setores":[{"id":"%s","nome":"Cadeira","tipo":"NUMERADO","capacidade":10,
                         "assentosLivres":9,"loteVigente":null,"disponivel":true},
                        {"id":"%s","nome":"Pista","tipo":"PISTA","capacidade":100,
                         "assentosLivres":null,"loteVigente":null,"disponivel":true}]}
            """
                .formatted(eventoId, setorNumerado, setorPista)));
    return new Reserva(reservaId, eventoId, estado, expiraEm, assento);
  }

  /**
   * Applies a reason through the use case, as the payment (US-30) and the reservation events
   * (US-32) will, one millisecond after the previous step so that the history has a clear order.
   */
  static TransicaoPedido transicionar(UUID pedidoId, MotivoTransicao motivo) {
    CLOCK.advance(Duration.ofMillis(1));
    return PEDIDO_SERVICE.transicionar(pedidoId, motivo);
  }

  /** Creates the order of the reservation through the API and returns its id. */
  static UUID criar(UUID cliente, Reserva reserva) throws Exception {
    HttpResponse<String> response = post(PEDIDOS, body(reserva.id()), token(cliente));
    assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
    return UUID.fromString(json(response).path("id").asString());
  }

  static String body(UUID reservaId) {
    return "{\"reservaId\":\"" + reservaId + "\"}";
  }

  static long pedidosDaReserva(UUID reservaId) {
    return JDBC.sql("SELECT COUNT(*) FROM pedido WHERE reserva_id = :id")
        .param("id", reservaId)
        .query(Long.class)
        .single();
  }

  static String estado(UUID pedidoId) {
    return JDBC.sql("SELECT estado FROM pedido WHERE id = :id")
        .param("id", pedidoId)
        .query(String.class)
        .single();
  }

  static int versao(UUID pedidoId) {
    return JDBC.sql("SELECT versao FROM pedido WHERE id = :id")
        .param("id", pedidoId)
        .query(Integer.class)
        .single();
  }

  static List<Linha> historico(UUID pedidoId) {
    return JDBC.sql(
            """
            SELECT estado_origem, estado_destino, aceita, motivo FROM historico_pedido
            WHERE pedido_id = :id ORDER BY ocorrido_em, id
            """)
        .param("id", pedidoId)
        .query(
            (row, rowNumber) ->
                new Linha(
                    row.getString("estado_origem"),
                    row.getString("estado_destino"),
                    row.getBoolean("aceita"),
                    row.getString("motivo")))
        .list();
  }

  static Instant ultimaTransicao(UUID pedidoId) {
    return JDBC.sql(
            """
            SELECT max(ocorrido_em) FROM historico_pedido WHERE pedido_id = :id AND aceita
            """)
        .param("id", pedidoId)
        .query(java.time.OffsetDateTime.class)
        .single()
        .toInstant();
  }

  static List<Mensagem> outbox(UUID pedidoId) {
    return JDBC.sql(
            """
            SELECT agregado_tipo, tipo_evento, payload::text AS payload FROM outbox
            WHERE agregado_id = :id ORDER BY sequencia
            """)
        .param("id", pedidoId)
        .query(
            (row, rowNumber) ->
                new Mensagem(
                    row.getString("agregado_tipo"),
                    row.getString("tipo_evento"),
                    JSON.readTree(row.getString("payload"))))
        .list();
  }

  // ---------------------------------------------------------------- HTTP and tokens

  static HttpResponse<String> post(String path, String body, String token) throws Exception {
    return send(
        request(path, token)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)));
  }

  static HttpResponse<String> get(String path, String token) throws Exception {
    return send(request(path, token).GET());
  }

  static HttpRequest.Builder request(String path, String token) {
    String port = SERVICE.getEnvironment().getProperty("local.server.port");
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (token != null) {
      request.header("Authorization", "Bearer " + token);
    }
    return request;
  }

  static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
    return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  static JsonNode json(HttpResponse<String> response) {
    return JSON.readTree(response.body());
  }

  /** Access token of a customer with name and e-mail, as Keycloak issues it. */
  static String token(UUID sub) throws Exception {
    return sign(
        baseClaims(sub).claim("name", "Maria Silva").claim("email", "maria@example.com").build());
  }

  static JWTClaimsSet.Builder baseClaims(UUID sub) {
    Instant now = Instant.now();
    return new JWTClaimsSet.Builder()
        .issuer(ISSUER)
        .subject(sub.toString())
        .issueTime(Date.from(now))
        .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))))
        .claim("realm_access", Map.of("roles", List.of("CLIENTE")));
  }

  static String sign(JWTClaimsSet claims) throws Exception {
    SignedJWT jwt =
        new SignedJWT(
            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(REALM_KEY.getKeyID()).build(), claims);
    jwt.sign(new RSASSASigner(REALM_KEY));
    return jwt.serialize();
  }

  static HttpServer jwksServer(RSAKey key) throws IOException {
    byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
    HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/certs",
        exchange -> {
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, jwks.length);
          exchange.getResponseBody().write(jwks);
          exchange.close();
        });
    server.start();
    return server;
  }

  /** The Inventário: answers each path registered in INVENTARIO_ROUTES, 404 otherwise. */
  static HttpServer inventarioServer() throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          String path = exchange.getRequestURI().getPath();
          String authorization = exchange.getRequestHeaders().getFirst("Authorization");
          if (authorization != null) {
            INVENTARIO_AUTHORIZATION.put(path, authorization);
          }
          FakeResponse response = INVENTARIO_ROUTES.getOrDefault(path, new FakeResponse(404, "{}"));
          byte[] bytes = response.body().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(response.status(), bytes.length);
          exchange.getResponseBody().write(bytes);
          exchange.close();
        });
    server.setExecutor(Executors.newFixedThreadPool(4));
    server.start();
    return server;
  }
}
