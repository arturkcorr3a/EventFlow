package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Lote;
import br.pucrs.eventflow.inventario.domain.TipoSetor;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read side of the public catalog: queries over published events only. */
public interface CatalogoRepository {

  /** A sector with the number of its free seats (null in a general admission sector). */
  record SetorComLivres(
      UUID id, String nome, TipoSetor tipo, int capacidade, Integer assentosLivres) {}

  /** Published events matching the filters, by date (0-based page). */
  Pagina<EventoNoCatalogo> buscar(FiltroCatalogo filtro, int pagina, int tamanho);

  /** A published event; empty for any other state or an unknown id. */
  Optional<EventoNoCatalogo> evento(UUID id);

  /** The sectors of the event, in definition order. */
  List<SetorComLivres> setores(UUID eventoId);

  /** Every lot of the event's sectors. */
  List<Lote> lotes(UUID eventoId);
}
