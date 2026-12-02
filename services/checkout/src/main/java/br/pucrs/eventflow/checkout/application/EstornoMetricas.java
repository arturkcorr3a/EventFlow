package br.pucrs.eventflow.checkout.application;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Counter {@code eventflow.pagamento.estorno} ({@code eventflow_pagamento_estorno_total} in
 * Prometheus) tagged with {@code resultado}: refunds requested, concluded and failed attempts to
 * conclude them (US-30, design D3).
 */
@Component
public class EstornoMetricas {

  /** Name of the counter. */
  public static final String METRIC = "eventflow.pagamento.estorno";

  private final MeterRegistry registry;

  /** Creates the counters over the registry. */
  public EstornoMetricas(MeterRegistry registry) {
    this.registry = registry;
  }

  /** A late approval was turned into a pending refund; counted once its transaction commits. */
  public void solicitado() {
    Counter counter = counter("solicitado");
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              counter.increment();
            }
          });
    } else {
      counter.increment();
    }
  }

  /** The gateway confirmed a refund. */
  public void concluido() {
    counter("concluido").increment();
  }

  /** The gateway did not confirm a refund; it is tried again later. */
  public void falha() {
    counter("falha").increment();
  }

  private Counter counter(String resultado) {
    return Counter.builder(METRIC)
        .description("Refunds of payment approvals the order could not take")
        .tag("resultado", resultado)
        .register(registry);
  }
}
