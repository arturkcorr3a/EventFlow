package br.pucrs.eventflow.checkout.application;

import java.time.Duration;

/**
 * Deadlines and limits of the payment (US-30, design D1 and D3).
 *
 * @param margemInicio a payment only starts while more than this is left before {@code expiraEm}
 *     (60 s by default)
 * @param margemConfirmacao an approval only pays the order until {@code expiraEm} minus this (10 s
 *     by default), so that the sale reaches the Inventário before the reservation is released
 * @param loteEstorno how many pending refunds one run of the refund worker handles
 */
public record PagamentoSettings(
    Duration margemInicio, Duration margemConfirmacao, int loteEstorno) {

  /** Rejects negative margins and an empty batch. */
  public PagamentoSettings {
    if (margemInicio == null || margemInicio.isNegative()) {
      throw new IllegalArgumentException("margemInicio must not be negative");
    }
    if (margemConfirmacao == null || margemConfirmacao.isNegative()) {
      throw new IllegalArgumentException("margemConfirmacao must not be negative");
    }
    if (loteEstorno < 1) {
      throw new IllegalArgumentException("loteEstorno must be at least 1");
    }
  }
}
