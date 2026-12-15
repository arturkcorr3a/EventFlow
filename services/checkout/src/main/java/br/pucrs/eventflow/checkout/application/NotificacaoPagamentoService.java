package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.EstadoPagamento;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.Pagamento;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Applies the payment webhook (US-30, design D6): once per {@code webhookId}, recorded in {@code
 * evento_processado} in the same transaction as its effect. An approval within the confirmation
 * margin pays the order; a late one, or one for an order already EXPIRADO or an attempt already
 * given up, is rejected and refunded (design D1.2 and D3); a refusal gives the order back to
 * RESERVADO within the deadline.
 */
@Service
public class NotificacaoPagamentoService {

  /** Consumer name in {@code evento_processado}, as for the reservation events (US-32). */
  public static final String CONSUMIDOR = EncerramentoReservaService.CONSUMIDOR;

  /** Origin of the webhooks in {@code evento_processado}. */
  public static final String ORIGEM = "webhook";

  private static final Logger LOG = LoggerFactory.getLogger(NotificacaoPagamentoService.class);

  private final EventoProcessadoRepository eventosProcessados;
  private final PedidoRepository pedidos;
  private final PagamentoRepository pagamentos;
  private final PedidoService pedidoService;
  private final PagamentoSettings settings;
  private final EstornoMetricas metricas;
  private final Clock clock;

  /** Creates the use case. */
  public NotificacaoPagamentoService(
      EventoProcessadoRepository eventosProcessados,
      PedidoRepository pedidos,
      PagamentoRepository pagamentos,
      PedidoService pedidoService,
      PagamentoSettings settings,
      EstornoMetricas metricas,
      Clock clock) {
    this.eventosProcessados = eventosProcessados;
    this.pedidos = pedidos;
    this.pagamentos = pagamentos;
    this.pedidoService = pedidoService;
    this.settings = settings;
    this.metricas = metricas;
    this.clock = clock;
  }

  /** What one webhook did. */
  public enum Efeito {
    /** The result was applied to the attempt and to the order. */
    APLICADO,
    /** The approval could not pay the order: the attempt waits for its refund. */
    ESTORNO_PENDENTE,
    /** The {@code webhookId} had already been processed. */
    REPETIDO,
    /** No attempt has this reference or charge. */
    DESCONHECIDO,
    /** The attempt was already decided by another notification. */
    IGNORADO
  }

  /** Applies one webhook. */
  @Transactional
  public Efeito processar(NotificacaoPagamento notificacao) {
    Instant agora = now();
    if (!eventosProcessados.registrarSeNovo(CONSUMIDOR, notificacao.webhookId(), ORIGEM, agora)) {
      LOG.debug("Ignoring repeated webhook {}", notificacao.webhookId());
      return Efeito.REPETIDO;
    }
    Optional<Pagamento> encontrado = find(notificacao);
    if (encontrado.isEmpty()) {
      LOG.warn(
          "Webhook {} refers to no payment (referencia {}, transacao {}); no effect",
          notificacao.webhookId(),
          notificacao.referencia(),
          notificacao.transacaoId());
      return Efeito.DESCONHECIDO;
    }
    UUID pedidoId = encontrado.get().pedidoId();
    // Same lock sequence as the start of the payment: the order, then the attempt.
    pedidos.lockById(pedidoId).orElseThrow(() -> new PedidoNaoEncontradoException(pedidoId));
    Pagamento pagamento = pagamentos.lockById(encontrado.get().id()).orElseThrow();
    return switch (notificacao.estado()) {
      case APROVADO -> approve(pagamento, notificacao, agora);
      case RECUSADO -> refuse(pagamento, notificacao, agora);
    };
  }

  private Efeito approve(Pagamento pagamento, NotificacaoPagamento notificacao, Instant agora) {
    if (pagamento.estado() == EstadoPagamento.FALHA) {
      // The Checkout gave the charge up, but the gateway did charge: give the money back.
      return refund(pagamento, notificacao, agora, "the attempt had already failed");
    }
    if (!pagamento.isPendente()) {
      return ignore(pagamento, notificacao);
    }
    TransicaoPedido transicao =
        pedidoService.transicionar(
            pagamento.pedidoId(), MotivoTransicao.PAGAMENTO_APROVADO, settings.margemConfirmacao());
    if (!transicao.aceita()) {
      return refund(
          pagamento,
          notificacao,
          agora,
          "the order is " + transicao.origem() + " and could not take the approval in time");
    }
    pagamentos.update(pagamento.aprovar(notificacao.transacaoId(), agora));
    LOG.info("Payment {} approved; order {} is PAGO", pagamento.id(), pagamento.pedidoId());
    return Efeito.APLICADO;
  }

  private Efeito refuse(Pagamento pagamento, NotificacaoPagamento notificacao, Instant agora) {
    if (!pagamento.isPendente()) {
      return ignore(pagamento, notificacao);
    }
    pagamentos.update(pagamento.recusar(notificacao.transacaoId(), notificacao.motivo(), agora));
    TransicaoPedido transicao =
        pedidoService.transicionar(pagamento.pedidoId(), MotivoTransicao.PAGAMENTO_RECUSADO);
    LOG.info(
        "Payment {} refused ({}); order {} is {}",
        pagamento.id(),
        notificacao.motivo(),
        pagamento.pedidoId(),
        transicao.aceita() ? transicao.destino() : transicao.origem());
    return Efeito.APLICADO;
  }

  private Efeito refund(
      Pagamento pagamento, NotificacaoPagamento notificacao, Instant agora, String porque) {
    pagamentos.update(pagamento.exigirEstorno(notificacao.transacaoId(), agora));
    metricas.solicitado();
    LOG.warn(
        "Approval of payment {} of order {} not applied ({}); refund pending",
        pagamento.id(),
        pagamento.pedidoId(),
        porque);
    return Efeito.ESTORNO_PENDENTE;
  }

  private Efeito ignore(Pagamento pagamento, NotificacaoPagamento notificacao) {
    LOG.warn(
        "Webhook {} ({}) for payment {} already {}; no effect",
        notificacao.webhookId(),
        notificacao.estado(),
        pagamento.id(),
        pagamento.estado());
    return Efeito.IGNORADO;
  }

  /** By the reference (the id of the attempt) or, failing that, by the charge. */
  private Optional<Pagamento> find(NotificacaoPagamento notificacao) {
    Optional<Pagamento> porReferencia = referencia(notificacao).flatMap(pagamentos::findById);
    return porReferencia.isPresent()
        ? porReferencia
        : pagamentos.findByTransacaoId(notificacao.transacaoId());
  }

  private static Optional<UUID> referencia(NotificacaoPagamento notificacao) {
    try {
      return Optional.ofNullable(notificacao.referencia()).map(UUID::fromString);
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  /** Truncated to the precision of PostgreSQL timestamps, so that stored values compare equal. */
  private Instant now() {
    return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
  }
}
