package br.pucrs.eventflow.simulador.domain;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A charge received by the simulator. Its outcome is decided at creation and announced when the
 * webhook is first sent, which moves it from {@link EstadoCobranca#PENDENTE} to the final state.
 *
 * <p>Thread-safe: webhook deliveries run on scheduler threads while requests read the charge.
 */
public final class Cobranca {

  private final UUID transacaoId;
  private final UUID webhookId;
  private final String referencia;
  private final BigDecimal valor;
  private final String cartaoFinal;
  private final URI urlRetorno;
  private final EstadoCobranca estadoFinal;
  private final MotivoRecusa motivo;
  private final Instant criadaEm;

  private EstadoCobranca estado = EstadoCobranca.PENDENTE;
  private NotificacaoPagamento notificacao;
  private int tentativas;
  private boolean entregue;
  private Integer ultimoStatusHttp;
  private Instant estornadaEm;

  private Cobranca(
      UUID transacaoId, UUID webhookId, DadosCobranca dados, Cenario cenario, Instant criadaEm) {
    this.transacaoId = Objects.requireNonNull(transacaoId);
    this.webhookId = Objects.requireNonNull(webhookId);
    this.referencia = dados.referencia();
    this.valor = dados.valor();
    this.cartaoFinal = dados.cartaoFinal();
    this.urlRetorno = dados.urlRetorno();
    this.estadoFinal = cenario.estadoFinal();
    this.motivo = cenario.motivo();
    this.criadaEm = Objects.requireNonNull(criadaEm);
  }

  /**
   * Creates a pending charge.
   *
   * @throws IllegalArgumentException for the error scenario, which creates no charge
   */
  public static Cobranca criar(
      UUID transacaoId, UUID webhookId, DadosCobranca dados, Cenario cenario, Instant agora) {
    if (cenario.falha()) {
      throw new IllegalArgumentException("The error scenario does not create a charge");
    }
    return new Cobranca(transacaoId, webhookId, dados, cenario, agora);
  }

  /**
   * Concludes the charge on its first webhook delivery and freezes the notification. Later calls
   * return the same notification.
   */
  public synchronized NotificacaoPagamento concluir(Instant agora) {
    if (notificacao == null) {
      estado = estadoFinal;
      notificacao =
          new NotificacaoPagamento(
              webhookId, transacaoId, referencia, estadoFinal, motivo, valor, agora);
    }
    return notificacao;
  }

  /**
   * Notification of a concluded charge, for a manual resend.
   *
   * @throws CobrancaPendenteException when the webhook was not sent yet
   */
  public synchronized NotificacaoPagamento notificacaoConcluida() {
    if (notificacao == null) {
      throw new CobrancaPendenteException(transacaoId);
    }
    return notificacao;
  }

  /**
   * Refunds an approved charge (US-30). The webhook notification does not change: a resend still
   * carries the approval.
   *
   * @return the instant of the refund
   * @throws CobrancaNaoEstornavelException when the charge is not {@link EstadoCobranca#APROVADO}
   */
  public synchronized Instant estornar(Instant agora) {
    if (estado != EstadoCobranca.APROVADO) {
      throw new CobrancaNaoEstornavelException(transacaoId, estado);
    }
    estado = EstadoCobranca.ESTORNADO;
    estornadaEm = Objects.requireNonNull(agora);
    return estornadaEm;
  }

  /** Instant of the refund, once the charge was refunded. */
  public synchronized Optional<Instant> estornadaEm() {
    return Optional.ofNullable(estornadaEm);
  }

  /** Reserves the number of the next webhook delivery, counting automatic and manual ones. */
  public synchronized int proximaTentativa() {
    return ++tentativas;
  }

  /** Records the outcome of a delivery; a charge stays delivered once one delivery succeeded. */
  public synchronized void registrarEntrega(Integer statusHttp, boolean sucesso) {
    ultimoStatusHttp = statusHttp;
    entregue = entregue || sucesso;
  }

  /** Identifier of the charge ({@code gateway_transacao_id} in the Checkout). */
  public UUID transacaoId() {
    return transacaoId;
  }

  /** Stable identifier of the webhook notification. */
  public UUID webhookId() {
    return webhookId;
  }

  /** Identifier sent by the caller. */
  public String referencia() {
    return referencia;
  }

  /** Amount of the charge. */
  public BigDecimal valor() {
    return valor;
  }

  /** Last four digits of the card. */
  public String cartaoFinal() {
    return cartaoFinal;
  }

  /** URL that receives the webhook. */
  public URI urlRetorno() {
    return urlRetorno;
  }

  /** Instant the charge was created. */
  public Instant criadaEm() {
    return criadaEm;
  }

  /** Current state: pending until the first webhook delivery. */
  public synchronized EstadoCobranca estado() {
    return estado;
  }

  /** Decline reason, known only once the charge is concluded. */
  public synchronized Optional<MotivoRecusa> motivo() {
    return notificacao == null ? Optional.empty() : Optional.ofNullable(motivo);
  }

  /** Instant the charge was concluded, once the webhook was first sent. */
  public synchronized Optional<Instant> concluidaEm() {
    return Optional.ofNullable(notificacao).map(NotificacaoPagamento::ocorridoEm);
  }

  /** Number of webhook deliveries so far, automatic and manual. */
  public synchronized int tentativas() {
    return tentativas;
  }

  /** Whether some webhook delivery was answered with 2xx. */
  public synchronized boolean entregue() {
    return entregue;
  }

  /** Status of the last webhook delivery, empty without answer. */
  public synchronized Optional<Integer> ultimoStatusHttp() {
    return Optional.ofNullable(ultimoStatusHttp);
  }
}
