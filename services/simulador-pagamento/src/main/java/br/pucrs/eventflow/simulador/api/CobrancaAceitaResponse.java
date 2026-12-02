package br.pucrs.eventflow.simulador.api;

import br.pucrs.eventflow.simulador.application.CobrancaAceita;
import br.pucrs.eventflow.simulador.domain.EstadoCobranca;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Body of the {@code 202} answer to a charge: always pending, the outcome comes by webhook. */
record CobrancaAceitaResponse(
    UUID transacaoId,
    String referencia,
    BigDecimal valor,
    EstadoCobranca estado,
    String cartaoFinal,
    Instant criadaEm) {

  static CobrancaAceitaResponse de(CobrancaAceita aceita) {
    return new CobrancaAceitaResponse(
        aceita.transacaoId(),
        aceita.referencia(),
        aceita.valor(),
        EstadoCobranca.PENDENTE,
        aceita.cartaoFinal(),
        aceita.criadaEm());
  }
}
