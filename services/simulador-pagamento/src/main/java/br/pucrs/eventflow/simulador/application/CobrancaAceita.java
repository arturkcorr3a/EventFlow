package br.pucrs.eventflow.simulador.application;

import br.pucrs.eventflow.simulador.domain.Cobranca;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Answer to an accepted charge, kept under its {@code Idempotency-Key} so a repeated request gets
 * the same answer even after the charge was concluded.
 */
public record CobrancaAceita(
    UUID transacaoId, String referencia, BigDecimal valor, String cartaoFinal, Instant criadaEm) {

  static CobrancaAceita de(Cobranca cobranca) {
    return new CobrancaAceita(
        cobranca.transacaoId(),
        cobranca.referencia(),
        cobranca.valor(),
        cobranca.cartaoFinal(),
        cobranca.criadaEm());
  }
}
