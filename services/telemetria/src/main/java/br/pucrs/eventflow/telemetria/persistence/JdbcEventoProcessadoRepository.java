package br.pucrs.eventflow.telemetria.persistence;

import br.pucrs.eventflow.telemetria.application.EventoProcessadoRepository;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** JDBC implementation of {@link EventoProcessadoRepository} using {@code ON CONFLICT}. */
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
            .param("processadoEm", Timestamp.from(processadoEm))
            .update();
    return inserted == 1;
  }
}
