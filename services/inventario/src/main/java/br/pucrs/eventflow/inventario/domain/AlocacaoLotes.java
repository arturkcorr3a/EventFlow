package br.pucrs.eventflow.inventario.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Picks the lot of each place of a sector (US-23, design D4), following the rule of US-20 for the
 * lot on sale ({@link LoteVigente}): the places go to the current lot and, when it sells out in the
 * middle of the reservation, the rest go to the lot that the sell-out releases, and so on.
 */
public final class AlocacaoLotes {

  private AlocacaoLotes() {}

  /**
   * One lot per place, in the order the lots go on sale, or empty when the lots that would be on
   * sale do not have {@code quantidade} places together.
   *
   * @param lotes the lots of a single sector, in any order
   */
  public static Optional<List<Lote>> allocate(List<Lote> lotes, int quantidade, Instant now) {
    if (quantidade < 1) {
      throw new IllegalArgumentException("quantidade must be at least 1");
    }
    List<Lote> stock = new ArrayList<>(lotes);
    List<Lote> places = new ArrayList<>(quantidade);
    while (places.size() < quantidade) {
      Optional<Lote> vigente = LoteVigente.de(stock, now);
      if (vigente.isEmpty()) {
        return Optional.empty();
      }
      Lote lote = vigente.get();
      int taken = Math.min(lote.quantidadeDisponivel(), quantidade - places.size());
      for (int i = 0; i < taken; i++) {
        places.add(lote);
      }
      // Simulate the sale, so that a sold-out lot releases the next one as in LoteVigente.
      stock.set(stock.indexOf(lote), withAvailable(lote, lote.quantidadeDisponivel() - taken));
    }
    return Optional.of(List.copyOf(places));
  }

  private static Lote withAvailable(Lote lote, int disponivel) {
    return new Lote(
        lote.id(),
        lote.setorId(),
        lote.nome(),
        lote.ordem(),
        lote.preco(),
        lote.quantidade(),
        disponivel,
        lote.inicioVenda(),
        lote.fimVenda());
  }
}
