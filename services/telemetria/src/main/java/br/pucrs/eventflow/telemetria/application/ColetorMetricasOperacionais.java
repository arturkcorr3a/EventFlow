package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.PainelOperacional;

/** Output port that collects live operational metrics from the monitoring backend (US-44). */
public interface ColetorMetricasOperacionais {

  /**
   * Collects an operational snapshot for the requested rolling window.
   *
   * @param janelaMinutos rolling window in minutes (15, 30 or 60)
   * @return consolidated operational metrics snapshot
   */
  PainelOperacional coletar(int janelaMinutos);
}
