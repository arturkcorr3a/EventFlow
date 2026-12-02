package br.pucrs.eventflow.checkout.api;

import br.pucrs.eventflow.checkout.domain.Pagamento;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** A payment attempt as returned by the API (US-30). */
record PagamentoResponse(
    UUID id,
    UUID pedidoId,
    String estado,
    BigDecimal valor,
    String transacaoId,
    String motivoRecusa,
    Instant iniciadoEm,
    Instant concluidoEm,
    Instant estornadoEm) {

  static PagamentoResponse of(Pagamento pagamento) {
    return new PagamentoResponse(
        pagamento.id(),
        pagamento.pedidoId(),
        pagamento.estado().name(),
        pagamento.valor(),
        pagamento.gatewayTransacaoId(),
        pagamento.motivoRecusa(),
        pagamento.iniciadoEm(),
        pagamento.concluidoEm(),
        pagamento.estornadoEm());
  }
}
