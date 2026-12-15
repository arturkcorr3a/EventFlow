package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.EstadoPedido;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.Pagamento;
import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Starts the payment of an order (US-30, design D8). The attempt and the transition to AGUARDANDO
 * are committed before the gateway is called, and the synchronous answer of the gateway is applied
 * in a second transaction, which also completes the {@code Idempotency-Key} (design D7). The final
 * result comes later by webhook ({@link NotificacaoPagamentoService}).
 */
@Service
public class PagamentoService {

  private static final Logger LOG = LoggerFactory.getLogger(PagamentoService.class);

  private final PedidoRepository pedidos;
  private final PagamentoRepository pagamentos;
  private final PedidoService pedidoService;
  private final GatewayPagamento gateway;
  private final TransactionOperations transaction;
  private final PagamentoSettings settings;
  private final Clock clock;

  /** Creates the use case over the orders, the attempts, the gateway and the clock. */
  public PagamentoService(
      PedidoRepository pedidos,
      PagamentoRepository pagamentos,
      PedidoService pedidoService,
      GatewayPagamento gateway,
      TransactionOperations transaction,
      PagamentoSettings settings,
      Clock clock) {
    this.pedidos = pedidos;
    this.pagamentos = pagamentos;
    this.pedidoService = pedidoService;
    this.gateway = gateway;
    this.transaction = transaction;
    this.settings = settings;
    this.clock = clock;
  }

  /**
   * Starts the payment of an order of the customer with a card, once per {@code Idempotency-Key}:
   * the completion is called in the transaction that stores the synchronous answer of the gateway.
   *
   * @throws PedidoNaoEncontradoException when the order does not exist or is of another customer
   * @throws PagamentoEmAndamentoException when the order is AGUARDANDO
   * @throws PedidoEncerradoException when the order is PAGO or EXPIRADO
   * @throws PrazoPagamentoEncerradoException when too little is left before its deadline
   * @throws GatewayPagamentoIndisponivelException when the circuit is open or the charge could not
   *     reach the gateway; in the latter case the attempt is FALHA and the order back to RESERVADO
   * @throws PagamentoFalhouException when the gateway answered an error; the attempt is FALHA and
   *     the order back to RESERVADO
   */
  public PagamentoIniciado iniciar(
      UUID pedidoId,
      UUID clienteId,
      String numeroCartao,
      IdempotentCompletion<PagamentoIniciado> completion) {
    Pedido pedido =
        pedidos
            .findById(pedidoId)
            .filter(found -> found.isOwnedBy(clienteId))
            .orElseThrow(() -> new PedidoNaoEncontradoException(pedidoId));
    checkStart(pedido, now());
    if (!gateway.aceitaChamadas()) {
      throw new GatewayPagamentoIndisponivelException(
          "circuit breaker of the payment gateway is open; order " + pedidoId + " not changed");
    }

    Pagamento pagamento = transaction.execute(status -> start(pedidoId));
    GatewayPagamento.ResultadoCobranca resultado =
        gateway.cobrar(
            new GatewayPagamento.Cobranca(pagamento.id(), pagamento.valor(), numeroCartao));
    Desfecho desfecho =
        transaction.execute(status -> apply(pedidoId, pagamento.id(), resultado, completion));

    return switch (desfecho) {
      case Concluido concluido -> concluido.iniciado();
      case Falhou falhou when falhou.naoEnviada() ->
          throw new GatewayPagamentoIndisponivelException(
              "charge of payment " + pagamento.id() + " not sent: " + falhou.detalhe());
      case Falhou falhou ->
          throw new PagamentoFalhouException(
              "charge of payment " + pagamento.id() + " failed: " + falhou.detalhe());
    };
  }

  /** The payment attempts of an order, oldest first; ownership is checked by the caller. */
  @Transactional(readOnly = true)
  public List<Pagamento> listar(UUID pedidoId) {
    return pagamentos.findByPedidoId(pedidoId);
  }

  /** Transaction 1: the order locked, checked again, a pending attempt and PAGAMENTO_INICIADO. */
  private Pagamento start(UUID pedidoId) {
    Pedido pedido =
        pedidos.lockById(pedidoId).orElseThrow(() -> new PedidoNaoEncontradoException(pedidoId));
    Instant agora = now();
    checkStart(pedido, agora);
    Pagamento pagamento = Pagamento.iniciar(pedidoId, pedido.valorTotal(), agora);
    pagamentos.insert(pagamento);
    TransicaoPedido transicao =
        pedidoService.transicionar(pedidoId, MotivoTransicao.PAGAMENTO_INICIADO);
    if (!transicao.aceita()) {
      // Checked above under the same lock: it cannot happen, and nothing must be stored if it does.
      throw new IllegalStateException("order " + pedidoId + " refused PAGAMENTO_INICIADO");
    }
    return pagamento;
  }

  /** Transaction 2: the synchronous answer of the gateway (design D8, step 6). */
  private Desfecho apply(
      UUID pedidoId,
      UUID pagamentoId,
      GatewayPagamento.ResultadoCobranca resultado,
      IdempotentCompletion<PagamentoIniciado> completion) {
    pedidos.lockById(pedidoId).orElseThrow(() -> new PedidoNaoEncontradoException(pedidoId));
    Pagamento pagamento =
        pagamentos
            .lockById(pagamentoId)
            .orElseThrow(() -> new IllegalStateException("payment " + pagamentoId + " vanished"));
    switch (resultado) {
      case GatewayPagamento.Aceita aceita -> {
        Pagamento comTransacao = pagamento.comTransacao(aceita.transacaoId());
        if (!comTransacao.equals(pagamento)) {
          pagamentos.update(comTransacao);
        }
        return conclude(comTransacao, completion);
      }
      case GatewayPagamento.SemResposta semResposta -> {
        LOG.warn(
            "Payment {} of order {} got no answer from the gateway ({}); waiting for the webhook",
            pagamentoId,
            pedidoId,
            semResposta.detalhe());
        return conclude(pagamento, completion);
      }
      case GatewayPagamento.Falhou falhou -> {
        return fail(pedidoId, pagamento, falhou.detalhe(), false, completion);
      }
      case GatewayPagamento.NaoEnviada naoEnviada -> {
        return fail(pedidoId, pagamento, naoEnviada.detalhe(), true, completion);
      }
    }
  }

  /** The charge failed: FALHA and the order back to RESERVADO, unless a webhook came first. */
  private Desfecho fail(
      UUID pedidoId,
      Pagamento pagamento,
      String detalhe,
      boolean naoEnviada,
      IdempotentCompletion<PagamentoIniciado> completion) {
    if (!pagamento.isPendente()) {
      // A webhook already decided the attempt: its result stands.
      return conclude(pagamento, completion);
    }
    LOG.warn(
        "Payment {} of order {} failed in the gateway ({}); the order goes back to RESERVADO",
        pagamento.id(),
        pedidoId,
        detalhe);
    pagamentos.update(pagamento.falhar(now()));
    pedidoService.transicionar(pedidoId, MotivoTransicao.PAGAMENTO_FALHOU);
    return new Falhou(detalhe, naoEnviada);
  }

  private Concluido conclude(
      Pagamento pagamento, IdempotentCompletion<PagamentoIniciado> completion) {
    EstadoPedido estado =
        pedidos
            .findById(pagamento.pedidoId())
            .map(Pedido::estado)
            .orElseThrow(() -> new PedidoNaoEncontradoException(pagamento.pedidoId()));
    PagamentoIniciado iniciado = new PagamentoIniciado(pagamento, estado);
    completion.complete(iniciado);
    return new Concluido(iniciado);
  }

  /** The order may start a payment at {@code agora}; otherwise the reason, as an exception. */
  private void checkStart(Pedido pedido, Instant agora) {
    switch (pedido.estado()) {
      case AGUARDANDO ->
          throw new PagamentoEmAndamentoException(
              "order " + pedido.id() + " already has a payment in progress");
      case PAGO, EXPIRADO ->
          throw new PedidoEncerradoException("order " + pedido.id() + " is " + pedido.estado());
      default -> {
        if (!pedido.prazoParaIniciarPagamento(agora, settings.margemInicio())) {
          throw new PrazoPagamentoEncerradoException(
              "order " + pedido.id() + " expires at " + pedido.expiraEm());
        }
      }
    }
  }

  /** Truncated to the precision of PostgreSQL timestamps, so that stored values compare equal. */
  private Instant now() {
    return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
  }

  /** What the second transaction decided. */
  private sealed interface Desfecho permits Concluido, Falhou {}

  /** The key was completed with this answer. */
  private record Concluido(PagamentoIniciado iniciado) implements Desfecho {}

  /** The charge failed; the key is released by the caller when the exception is thrown. */
  private record Falhou(String detalhe, boolean naoEnviada) implements Desfecho {}
}
