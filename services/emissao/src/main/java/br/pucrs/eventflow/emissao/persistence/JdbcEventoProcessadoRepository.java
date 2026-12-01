package br.pucrs.eventflow.emissao.persistence;

import br.pucrs.eventflow.emissao.application.EventoProcessadoRepository;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code evento_processado} table of {@code emissao_db} (US-34, design D3). */
@Repository
class JdbcEventoProcessadoRepository implements EventoProcessadoRepository {

  private final JdbcClient jdbc;

  JdbcEventoProcessadoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean registrar(String consumidor, String eventoId, String origem, Instant em) {
    return jdbc.sql(
                """
                INSERT INTO evento_processado (consumidor, evento_id, origem, processado_em)
                VALUES (:consumidor, :evento, :origem, :em)
                ON CONFLICT (consumidor, evento_id) DO NOTHING
                """)
            .param("consumidor", consumidor)
            .param("evento", eventoId)
            .param("origem", origem)
            .param("em", em.atOffset(ZoneOffset.UTC))
            .update()
        == 1;
  }
}
