package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Mapa;
import br.pucrs.eventflow.inventario.domain.MapaAtual;
import java.util.List;
import java.util.UUID;

/** Storage of the seat map of events. */
public interface MapaRepository {

  /**
   * Locks the event and its seats until the end of the transaction and returns the stored map, so
   * that nothing reserves a seat between the check and the write.
   */
  MapaAtual carregarBloqueando(UUID eventoId);

  /** Makes the stored map equal to {@code novo}, keeping the id and state of seats that stay. */
  void aplicar(UUID eventoId, MapaAtual atual, Mapa novo);

  /** The sectors of the event with their rows and seat counts, in definition order. */
  List<SetorDoMapa> resumo(UUID eventoId);
}
