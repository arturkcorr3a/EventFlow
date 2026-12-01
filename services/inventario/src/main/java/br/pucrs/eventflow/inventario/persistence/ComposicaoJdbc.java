package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.ComposicaoEvento;
import br.pucrs.eventflow.inventario.domain.Composicao;
import br.pucrs.eventflow.inventario.domain.SetorResumo;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Sectors come from the {@code setor} table. Lots do not exist yet (US-20), so no event has one and
 * none can be published until that story makes {@code possuiLote} read them.
 */
@Component
class ComposicaoJdbc implements ComposicaoEvento {

  private final JdbcClient jdbc;

  ComposicaoJdbc(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Composicao de(UUID eventoId) {
    List<SetorResumo> setores =
        jdbc.sql("SELECT id, nome, tipo, capacidade FROM setor WHERE evento_id = :e ORDER BY ordem")
            .param("e", eventoId)
            .query(
                (r, row) ->
                    new SetorResumo(
                        r.getObject("id", UUID.class),
                        r.getString("nome"),
                        r.getString("tipo"),
                        r.getInt("capacidade")))
            .list();
    return new Composicao(setores, false);
  }
}
