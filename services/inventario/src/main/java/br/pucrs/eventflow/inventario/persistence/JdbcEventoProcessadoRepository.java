package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.EventoProcessadoRepository;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * {@link EventoProcessadoRepository} over {@code evento_processado}. {@code ON CONFLICT DO NOTHING}
 * makes a concurrent repeat wait for the first transaction and then insert nothing.
 */
@Repository
class JdbcEventoProcessadoRepository implements EventoProcessadoRepository {

  private final JdbcClient jdbc;

  JdbcEventoProcessadoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean registrarSeNovo(
      String consumidor, String eventoId, String origem, Instant processadoEm) {
    int inserted =
        jdbc.sql(
                """
                INSERT INTO evento_processado (consumidor, evento_id, origem, processado_em)
                VALUES (:consumidor, :eventoId, :origem, :processadoEm)
                ON CONFLICT (consumidor, evento_id) DO NOTHING
                """)
            .param("consumidor", consumidor)
            .param("eventoId", eventoId)
            .param("origem", origem)
            .param("processadoEm", processadoEm.atOffset(ZoneOffset.UTC))
            .update();
    return inserted == 1;
  }
}
