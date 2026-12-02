package br.pucrs.eventflow.checkout.application;

import br.pucrs.eventflow.checkout.domain.Pagamento;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Refunds the approvals the order could not take (US-30, design D3). Each run asks the gateway to
 * refund a batch of ESTORNO_PENDENTE attempts, with a key derived from the attempt, so that a
 * repeated request (another instance, or a retry after a lost answer) refunds once. The rows are
 * not locked during the HTTP call: the update only applies to an attempt still pending.
 */
@Service
public class EstornoService {

  /** Prefix of the {@code Idempotency-Key} of a refund, followed by the id of the attempt. */
  public static final String CHAVE_PREFIXO = "estorno-";

  private static final Logger LOG = LoggerFactory.getLogger(EstornoService.class);

  private final PagamentoRepository pagamentos;
  private final GatewayPagamento gateway;
  private final PagamentoSettings settings;
  private final EstornoMetricas metricas;
  private final Clock clock;

  /** Creates the use case. */
  public EstornoService(
      PagamentoRepository pagamentos,
      GatewayPagamento gateway,
      PagamentoSettings settings,
      EstornoMetricas metricas,
      Clock clock) {
    this.pagamentos = pagamentos;
    this.gateway = gateway;
    this.settings = settings;
    this.metricas = metricas;
    this.clock = clock;
  }

  /**
   * Asks the gateway to refund the pending attempts, oldest first.
   *
   * @return how many refunds were concluded in this run
   */
  public int estornarPendentes() {
    List<Pagamento> pendentes = pagamentos.findEstornosPendentes(settings.loteEstorno());
    int concluidos = 0;
    for (Pagamento pagamento : pendentes) {
      if (!gateway.estornar(pagamento.gatewayTransacaoId(), CHAVE_PREFIXO + pagamento.id())) {
        metricas.falha();
        LOG.warn(
            "Refund of payment {} (charge {}) not confirmed by the gateway; will retry",
            pagamento.id(),
            pagamento.gatewayTransacaoId());
        continue;
      }
      if (pagamentos.concluirEstorno(pagamento.estornar(now()))) {
        metricas.concluido();
        concluidos++;
        LOG.info(
            "Payment {} of order {} refunded (charge {})",
            pagamento.id(),
            pagamento.pedidoId(),
            pagamento.gatewayTransacaoId());
      }
    }
    return concluidos;
  }

  /** Truncated to the precision of PostgreSQL timestamps, so that stored values compare equal. */
  private Instant now() {
    return Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
  }
}
