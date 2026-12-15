package br.pucrs.eventflow.simulador.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import br.pucrs.eventflow.simulador.application.IdempotencyKeyException.Reason;
import br.pucrs.eventflow.simulador.domain.CartoesTeste;
import br.pucrs.eventflow.simulador.domain.Cobranca;
import br.pucrs.eventflow.simulador.domain.CobrancaPendenteException;
import br.pucrs.eventflow.simulador.domain.ConfiguracaoSimulador;
import br.pucrs.eventflow.simulador.domain.DadosCobranca;
import br.pucrs.eventflow.simulador.domain.EstadoCobranca;
import br.pucrs.eventflow.simulador.domain.ModoSimulacao;
import br.pucrs.eventflow.simulador.domain.NotificacaoPagamento;
import br.pucrs.eventflow.simulador.persistence.InMemoryCobrancaRepository;
import br.pucrs.eventflow.simulador.persistence.InMemoryIdempotencyStore;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Use cases of the charges with in-memory adapters and a fake webhook receiver. */
class CobrancaServiceTest {

  private static final String URL = "http://checkout.test/webhook";

  private final FakeSender sender = new FakeSender();
  private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
  private final InMemoryIdempotencyStore<CobrancaAceita> idempotency =
      new InMemoryIdempotencyStore<>();
  private final ConfiguracaoService configuracao =
      new ConfiguracaoService(
          new ConfiguracaoSimulador(
              ModoSimulacao.CARTAO, Duration.ofMillis(200), Duration.ofMillis(10)));
  private final CobrancaService service =
      new CobrancaService(
          new InMemoryCobrancaRepository(),
          idempotency,
          configuracao,
          new WebhookDeliveryService(
              sender,
              scheduler,
              new WebhookSettings(Duration.ofSeconds(1), Duration.ofMillis(10), 3),
              Clock.systemUTC()),
          Clock.systemUTC());

  @AfterEach
  void stop() {
    scheduler.shutdownNow();
  }

  @Test
  void acceptedChargeIsConcludedByTheWebhook() {
    CobrancaService.Resultado resultado = service.criar("k1", dados(CartoesTeste.RECUSADO));

    assertThat(resultado.replayed()).isFalse();
    UUID id = resultado.cobranca().transacaoId();
    await().until(() -> service.buscar(id).entregue());
    Cobranca cobranca = service.buscar(id);
    assertThat(cobranca.estado()).isEqualTo(EstadoCobranca.RECUSADO);
    assertThat(cobranca.tentativas()).isEqualTo(1);
    assertThat(sender.sent).singleElement().satisfies(s -> assertThat(s.attempt()).isEqualTo(1));
  }

  @Test
  void repeatedRequestReplaysWithoutNewChargeNorWebhook() {
    CobrancaService.Resultado primeira = service.criar("k1", dados(CartoesTeste.APROVADO));
    CobrancaService.Resultado segunda = service.criar("k1", dados(CartoesTeste.APROVADO));

    assertThat(segunda.replayed()).isTrue();
    assertThat(segunda.cobranca()).isEqualTo(primeira.cobranca());
    await().until(() -> sender.sent.size() == 1);
    await().during(Duration.ofMillis(100)).until(() -> sender.sent.size() == 1);
  }

  @Test
  void rejectsMissingBlankAndTooLongKeys() {
    assertReason(() -> service.criar(null, dados(CartoesTeste.APROVADO)), Reason.MISSING);
    assertReason(() -> service.criar("  ", dados(CartoesTeste.APROVADO)), Reason.MISSING);
    assertReason(
        () -> service.criar("k".repeat(256), dados(CartoesTeste.APROVADO)), Reason.INVALID);
    assertThat(service.criar("k".repeat(255), dados(CartoesTeste.APROVADO)).replayed()).isFalse();
  }

  @Test
  void keyWithAnotherBodyIsReused() {
    service.criar("k1", dados(CartoesTeste.APROVADO));

    assertReason(() -> service.criar("k1", dados(CartoesTeste.RECUSADO)), Reason.REUSED);
  }

  @Test
  void keyInProgressIsRejected() {
    idempotency.claim("k1", dados(CartoesTeste.APROVADO).hash());

    assertReason(() -> service.criar("k1", dados(CartoesTeste.APROVADO)), Reason.IN_PROGRESS);
  }

  @Test
  void simulatedFailureReleasesTheKey() {
    assertThatThrownBy(() -> service.criar("k1", dados(CartoesTeste.ERRO)))
        .isInstanceOf(SimulatedFailureException.class);

    configuracao.alterar("APROVADO", null, null);
    assertThat(service.criar("k1", dados(CartoesTeste.ERRO)).replayed()).isFalse();
    assertThat(sender.sent).isEmpty();
  }

  @Test
  void delayScenarioAnswersAfterTheDelay() {
    long start = System.nanoTime();

    service.criar("k1", dados(CartoesTeste.ATRASO));

    assertThat(Duration.ofNanos(System.nanoTime() - start))
        .isGreaterThanOrEqualTo(Duration.ofMillis(200));
  }

  @Test
  void retriesUntilTheMaximumOfAttempts() {
    sender.statuses.addAll(List.of(500, 500, 500, 500));

    UUID id = service.criar("k1", dados(CartoesTeste.APROVADO)).cobranca().transacaoId();

    await().until(() -> service.buscar(id).tentativas() == 3);
    await().during(Duration.ofMillis(100)).until(() -> sender.sent.size() == 3);
    assertThat(service.buscar(id).entregue()).isFalse();
    assertThat(sender.sent).extracting(Sent::attempt).containsExactly(1, 2, 3);
    assertThat(sender.sent)
        .extracting(Sent::notificacao)
        .containsOnly(sender.sent.getFirst().notificacao());
  }

  @Test
  void manualResendDeliversTheSameNotification() {
    UUID id = service.criar("k1", dados(CartoesTeste.APROVADO)).cobranca().transacaoId();
    await().until(() -> service.buscar(id).entregue());

    EntregaWebhook entrega = service.reenviarWebhook(id);

    assertThat(entrega.tentativa()).isEqualTo(2);
    assertThat(entrega.statusHttp()).isEqualTo(200);
    assertThat(entrega.entregue()).isTrue();
    assertThat(entrega.webhookId()).isEqualTo(service.buscar(id).webhookId());
    assertThat(sender.sent.get(1).notificacao()).isEqualTo(sender.sent.getFirst().notificacao());
  }

  @Test
  void resendBeforeTheFirstDeliveryIsRejected() {
    configuracao.alterar(null, null, 60_000L);
    UUID id = service.criar("k1", dados(CartoesTeste.APROVADO)).cobranca().transacaoId();

    assertThatThrownBy(() -> service.reenviarWebhook(id))
        .isInstanceOf(CobrancaPendenteException.class);
  }

  @Test
  void unknownChargeIsNotFound() {
    UUID id = UUID.randomUUID();

    assertThatThrownBy(() -> service.buscar(id)).isInstanceOf(CobrancaNaoEncontradaException.class);
    assertThatThrownBy(() -> service.reenviarWebhook(id))
        .isInstanceOf(CobrancaNaoEncontradaException.class);
  }

  private static void assertReason(Runnable call, Reason reason) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(
            IdempotencyKeyException.class, e -> assertThat(e.reason()).isEqualTo(reason));
  }

  private static DadosCobranca dados(String cartao) {
    return DadosCobranca.validar("pag-1", new BigDecimal("150.00"), cartao, URL);
  }

  private record Sent(URI url, NotificacaoPagamento notificacao, int attempt) {}

  /** Records the deliveries and answers the programmed statuses, then 200. */
  private static final class FakeSender implements WebhookSender {

    private final List<Sent> sent = new CopyOnWriteArrayList<>();
    private final Deque<Integer> statuses = new ArrayDeque<>();

    @Override
    public synchronized DeliveryResult send(
        URI url, NotificacaoPagamento notificacao, int attempt) {
      sent.add(new Sent(url, notificacao, attempt));
      Integer status = statuses.pollFirst();
      int answer = status == null ? 200 : status;
      return new DeliveryResult(answer, answer < 300);
    }
  }
}
