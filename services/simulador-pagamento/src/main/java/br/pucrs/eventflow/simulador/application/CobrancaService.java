package br.pucrs.eventflow.simulador.application;

import br.pucrs.eventflow.simulador.domain.Cenario;
import br.pucrs.eventflow.simulador.domain.Cobranca;
import br.pucrs.eventflow.simulador.domain.ConfiguracaoSimulador;
import br.pucrs.eventflow.simulador.domain.DadosCobranca;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Creates, reads and resends the webhook of simulated charges. */
public class CobrancaService {

  /** Longest accepted {@code Idempotency-Key}. */
  public static final int MAX_KEY_LENGTH = 255;

  private static final Logger LOG = LoggerFactory.getLogger(CobrancaService.class);

  private final CobrancaRepository cobrancas;
  private final IdempotencyStore<CobrancaAceita> idempotency;
  private final ConfiguracaoService configuracao;
  private final WebhookDeliveryService webhooks;
  private final Clock clock;

  /** Creates the service with its ports, configuration and clock. */
  public CobrancaService(
      CobrancaRepository cobrancas,
      IdempotencyStore<CobrancaAceita> idempotency,
      ConfiguracaoService configuracao,
      WebhookDeliveryService webhooks,
      Clock clock) {
    this.cobrancas = cobrancas;
    this.idempotency = idempotency;
    this.configuracao = configuracao;
    this.webhooks = webhooks;
    this.clock = clock;
  }

  /**
   * Answer to a charge creation.
   *
   * @param cobranca the accepted charge, as answered the first time
   * @param replayed whether this is the stored answer of a repeated request
   */
  public record Resultado(CobrancaAceita cobranca, boolean replayed) {}

  /**
   * Creates a charge under an idempotency key.
   *
   * @throws IdempotencyKeyException when the key is missing, invalid, reused or in progress
   * @throws SimulatedFailureException in the error scenario; the key is released
   */
  public Resultado criar(String idempotencyKey, DadosCobranca dados) {
    validateKey(idempotencyKey);
    switch (idempotency.claim(idempotencyKey, dados.hash())) {
      case IdempotencyStore.Replay<CobrancaAceita> replay -> {
        LOG.info("Charge {} replayed for a repeated request", replay.response().transacaoId());
        return new Resultado(replay.response(), true);
      }
      case IdempotencyStore.InProgress<CobrancaAceita> p ->
          throw new IdempotencyKeyException(IdempotencyKeyException.Reason.IN_PROGRESS);
      case IdempotencyStore.Mismatch<CobrancaAceita> m ->
          throw new IdempotencyKeyException(IdempotencyKeyException.Reason.REUSED);
      case IdempotencyStore.Started<CobrancaAceita> s -> {
        // Processed below
      }
    }
    boolean completed = false;
    try {
      Resultado resultado = process(idempotencyKey, dados);
      completed = true;
      return resultado;
    } finally {
      if (!completed) {
        idempotency.release(idempotencyKey);
      }
    }
  }

  /** Reads a charge. */
  public Cobranca buscar(UUID transacaoId) {
    return cobrancas
        .findById(transacaoId)
        .orElseThrow(() -> new CobrancaNaoEncontradaException(transacaoId));
  }

  /**
   * Delivers the webhook of a concluded charge once more.
   *
   * @throws br.pucrs.eventflow.simulador.domain.CobrancaPendenteException before the first delivery
   */
  public EntregaWebhook reenviarWebhook(UUID transacaoId) {
    return webhooks.resend(buscar(transacaoId));
  }

  private Resultado process(String idempotencyKey, DadosCobranca dados) {
    ConfiguracaoSimulador config = configuracao.atual();
    Cenario cenario = config.cenarioPara(dados.numeroCartao());
    if (cenario.falha()) {
      LOG.warn(
          "Simulated failure for reference {} (card ending {}, mode {})",
          dados.referencia(),
          dados.cartaoFinal(),
          config.modo());
      throw new SimulatedFailureException();
    }
    if (cenario.atrasaResposta()) {
      sleep(config.atrasoResposta());
    }
    Cobranca cobranca =
        Cobranca.criar(UUID.randomUUID(), UUID.randomUUID(), dados, cenario, clock.instant());
    cobrancas.save(cobranca);
    CobrancaAceita aceita = CobrancaAceita.de(cobranca);
    idempotency.complete(idempotencyKey, aceita);
    webhooks.schedule(cobranca, config.atrasoWebhook());
    LOG.info(
        "Charge {} accepted: reference={}, card ending {}, scenario={}, mode={}",
        cobranca.transacaoId(),
        cobranca.referencia(),
        cobranca.cartaoFinal(),
        cenario,
        config.modo());
    return new Resultado(aceita, false);
  }

  /** Validates the {@code Idempotency-Key} header of a request. */
  static void validateKey(String key) {
    if (key == null || key.isBlank()) {
      throw new IdempotencyKeyException(IdempotencyKeyException.Reason.MISSING);
    }
    if (key.length() > MAX_KEY_LENGTH) {
      throw new IdempotencyKeyException(IdempotencyKeyException.Reason.INVALID);
    }
  }

  private static void sleep(Duration delay) {
    try {
      Thread.sleep(delay);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while delaying the answer", e);
    }
  }
}
