package br.pucrs.eventflow.inventario.domain;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Which lot of a sector is on sale. A function of the clock and of the availability, calculated on
 * every read: nothing is scheduled, so it holds across restarts and follows the stock as
 * reservations come and go.
 */
public final class LoteVigente {

  private LoteVigente() {}

  /**
   * Walks the lots by start of sale. A sold-out lot is skipped and releases the next one; an
   * expired lot is skipped; the first lot left is on sale if its period has started or if the
   * previous lot sold out. Otherwise (the previous one only expired and the next has not started)
   * nothing is on sale.
   */
  public static Optional<Lote> de(List<Lote> lotesDoSetor, Instant agora) {
    boolean anteriorEsgotado = false;
    for (Lote lote :
        lotesDoSetor.stream().sorted(Comparator.comparing(Lote::inicioVenda)).toList()) {
      if (lote.esgotado()) {
        anteriorEsgotado = true;
      } else if (lote.vencido(agora)) {
        anteriorEsgotado = false;
      } else if (lote.iniciado(agora) || anteriorEsgotado) {
        return Optional.of(lote);
      } else {
        return Optional.empty();
      }
    }
    return Optional.empty();
  }

  /** The situation of a lot, given the lot that is on sale in its sector (if any). */
  public static SituacaoLote situacao(Lote lote, Optional<Lote> vigente, Instant agora) {
    if (vigente.isPresent() && vigente.get().id().equals(lote.id())) {
      return SituacaoLote.VIGENTE;
    }
    if (lote.esgotado()) {
      return SituacaoLote.ESGOTADO;
    }
    return lote.vencido(agora) ? SituacaoLote.ENCERRADO : SituacaoLote.AGUARDANDO;
  }
}
