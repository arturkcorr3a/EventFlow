package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.ComposicaoEvento;
import br.pucrs.eventflow.inventario.domain.Composicao;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Provisional: sectors and lots do not exist yet (US-19 and US-20), so no event has a map or a lot
 * and none can be published. US-19 and US-20 replace this class with one that reads the tables.
 */
@Component
class ComposicaoVazia implements ComposicaoEvento {

  @Override
  public Composicao de(UUID eventoId) {
    return new Composicao(List.of(), false);
  }
}
