package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Composicao;
import java.util.UUID;

/**
 * Port to the map and the lots of an event. Sectors and lots arrive with US-19 and US-20, which
 * replace the provisional implementation.
 */
public interface ComposicaoEvento {

  /** Sectors and lot availability of the event, as they are now. */
  Composicao de(UUID eventoId);
}
