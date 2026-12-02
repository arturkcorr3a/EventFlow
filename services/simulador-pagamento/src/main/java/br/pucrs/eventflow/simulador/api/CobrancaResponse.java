package br.pucrs.eventflow.simulador.api;

import br.pucrs.eventflow.simulador.domain.Cobranca;
import br.pucrs.eventflow.simulador.domain.EstadoCobranca;
import br.pucrs.eventflow.simulador.domain.MotivoRecusa;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;

/** Body of {@code GET /api/simulador-pagamento/cobrancas/{transacaoId}}. */
record CobrancaResponse(
    UUID transacaoId,
    String referencia,
    BigDecimal valor,
    EstadoCobranca estado,
    MotivoRecusa motivo,
    String cartaoFinal,
    URI urlRetorno,
    Instant criadaEm,
    Instant concluidaEm,
    Instant estornadaEm,
    Webhook webhook) {

  /** Delivery status of the webhook of the charge. */
  record Webhook(UUID webhookId, int tentativas, boolean entregue, Integer ultimoStatusHttp) {}

  static CobrancaResponse de(Cobranca cobranca) {
    return new CobrancaResponse(
        cobranca.transacaoId(),
        cobranca.referencia(),
        cobranca.valor(),
        cobranca.estado(),
        cobranca.motivo().orElse(null),
        cobranca.cartaoFinal(),
        cobranca.urlRetorno(),
        cobranca.criadaEm(),
        cobranca.concluidaEm().orElse(null),
        cobranca.estornadaEm().orElse(null),
        new Webhook(
            cobranca.webhookId(),
            cobranca.tentativas(),
            cobranca.entregue(),
            cobranca.ultimoStatusHttp().orElse(null)));
  }
}
