package br.pucrs.eventflow.telemetria.persistence;

import br.pucrs.eventflow.telemetria.application.TelemetriaIngestaoRepository;
import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoPublicado;
import br.pucrs.eventflow.telemetria.domain.SetorPublicado;
import java.sql.Timestamp;
import java.sql.Types;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** JDBC implementation of {@link TelemetriaIngestaoRepository}. */
@Repository
class JdbcTelemetriaIngestaoRepository implements TelemetriaIngestaoRepository {

  private final JdbcClient jdbc;

  JdbcTelemetriaIngestaoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void salvarNavegacao(EventoNavegacao evento) {
    jdbc.sql(
            """
            INSERT INTO evento_navegacao
              (id, evento_id, sessao_id, cliente_id, tipo, setor_id, ocorrido_em)
            VALUES
              (:id, :eventoId, :sessaoId, :clienteId, :tipo, :setorId, :ocorridoEm)
            ON CONFLICT (id) DO NOTHING
            """)
        .param("id", evento.id())
        .param("eventoId", evento.eventoId())
        .param("sessaoId", evento.sessaoId())
        .param("clienteId", evento.clienteId(), Types.OTHER)
        .param("tipo", evento.tipo().name())
        .param("setorId", evento.setorId(), Types.OTHER)
        .param("ocorridoEm", Timestamp.from(evento.ocorridoEm()))
        .update();
  }

  @Override
  public void salvarEventoReferencia(EventoPublicado evento) {
    jdbc.sql(
            """
            INSERT INTO evento_ref (evento_id, organizador_usuario_id, nome)
            VALUES (:eventoId, :organizadorUsuarioId, :nome)
            ON CONFLICT (evento_id) DO UPDATE
              SET organizador_usuario_id = EXCLUDED.organizador_usuario_id,
                  nome = EXCLUDED.nome
            """)
        .param("eventoId", evento.eventoId())
        .param("organizadorUsuarioId", evento.organizadorUsuarioId())
        .param("nome", evento.nome())
        .update();

    for (SetorPublicado setor : evento.setores()) {
      jdbc.sql(
              """
              INSERT INTO setor_ref (setor_id, evento_id, nome, capacidade)
              VALUES (:setorId, :eventoId, :nome, :capacidade)
              ON CONFLICT (setor_id) DO UPDATE
                SET evento_id = EXCLUDED.evento_id,
                    nome = EXCLUDED.nome,
                    capacidade = EXCLUDED.capacidade
              """)
          .param("setorId", setor.setorId())
          .param("eventoId", evento.eventoId())
          .param("nome", setor.nome())
          .param("capacidade", setor.capacidade())
          .update();
    }
  }
}
