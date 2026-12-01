package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.PainelOperacional;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Use case that serves the platform operational health dashboard to Operador and Admin (US-44). */
@Service
public class PainelOperacionalService {

  /** Supported rolling windows in minutes. */
  public static final Set<Integer> JANELAS_PERMITIDAS = Set.of(15, 30, 60);

  /** Default rolling window in minutes when omitted. */
  public static final int JANELA_PADRAO_MINUTOS = 15;

  private final ColetorMetricasOperacionais coletor;

  /** Creates the operational dashboard use case backed by the metrics collector port. */
  public PainelOperacionalService(ColetorMetricasOperacionais coletor) {
    this.coletor = coletor;
  }

  /**
   * Returns the operational health snapshot for the given rolling window.
   *
   * @param janelaMinutos rolling window in minutes (15, 30 or 60); defaults to 15 when {@code null}
   * @return consolidated operational metrics snapshot
   * @throws IllegalArgumentException if {@code janelaMinutos} is not in {@link #JANELAS_PERMITIDAS}
   */
  public PainelOperacional consultar(Integer janelaMinutos) {
    int janela = janelaMinutos == null ? JANELA_PADRAO_MINUTOS : janelaMinutos;
    if (!JANELAS_PERMITIDAS.contains(janela)) {
      throw new IllegalArgumentException(
          "janelaMinutos deve ser 15, 30 ou 60 (recebido: " + janela + ")");
    }
    return coletor.coletar(janela);
  }
}
