package br.pucrs.eventflow.telemetria.persistence;

import br.pucrs.eventflow.telemetria.application.MetricasRepository;
import br.pucrs.eventflow.telemetria.domain.EventoResumo;
import br.pucrs.eventflow.telemetria.domain.IncrementoMetrica;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.OcupacaoSetor;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** JDBC implementation of {@link MetricasRepository} using atomic PostgreSQL upserts. */
@Repository
class JdbcMetricasRepository implements MetricasRepository {

  private final JdbcClient jdbc;

  JdbcMetricasRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<EventoResumo> listarEventosDoOrganizador(UUID organizadorUsuarioId) {
    return jdbc.sql(
            """
            SELECT evento_id, nome
            FROM evento_ref
            WHERE organizador_usuario_id = :organizadorUsuarioId
            ORDER BY nome ASC, evento_id ASC
            """)
        .param("organizadorUsuarioId", organizadorUsuarioId)
        .query(
            (rs, rowNum) ->
                new EventoResumo(rs.getObject("evento_id", UUID.class), rs.getString("nome")))
        .list();
  }

  @Override
  public Optional<EventoResumo> buscarEventoDoOrganizador(
      UUID eventoId, UUID organizadorUsuarioId) {
    return jdbc.sql(
            """
            SELECT evento_id, nome
            FROM evento_ref
            WHERE evento_id = :eventoId AND organizador_usuario_id = :organizadorUsuarioId
            """)
        .param("eventoId", eventoId)
        .param("organizadorUsuarioId", organizadorUsuarioId)
        .query(
            (rs, rowNum) ->
                new EventoResumo(rs.getObject("evento_id", UUID.class), rs.getString("nome")))
        .optional();
  }

  @Override
  public void incrementarJanela(UUID eventoId, Instant janelaInicio, IncrementoMetrica delta) {
    jdbc.sql(
            """
            INSERT INTO metrica_janela (
              evento_id, janela_inicio, visitas, ingressos_vendidos, receita,
              reservas_criadas, reservas_expiradas, reservas_canceladas, pedidos_pagos
            )
            VALUES (
              :eventoId, :janelaInicio, :visitas, :ingressosVendidos, :receita,
              :reservasCriadas, :reservasExpiradas, :reservasCanceladas, :pedidosPagos
            )
            ON CONFLICT (evento_id, janela_inicio) DO UPDATE SET
              visitas = metrica_janela.visitas + EXCLUDED.visitas,
              ingressos_vendidos = metrica_janela.ingressos_vendidos + EXCLUDED.ingressos_vendidos,
              receita = metrica_janela.receita + EXCLUDED.receita,
              reservas_criadas = metrica_janela.reservas_criadas + EXCLUDED.reservas_criadas,
              reservas_expiradas = metrica_janela.reservas_expiradas + EXCLUDED.reservas_expiradas,
              reservas_canceladas =
                metrica_janela.reservas_canceladas + EXCLUDED.reservas_canceladas,
              pedidos_pagos = metrica_janela.pedidos_pagos + EXCLUDED.pedidos_pagos
            """)
        .param("eventoId", eventoId)
        .param("janelaInicio", Timestamp.from(janelaInicio))
        .param("visitas", delta.visitas())
        .param("ingressosVendidos", delta.ingressosVendidos())
        .param("receita", delta.receita())
        .param("reservasCriadas", delta.reservasCriadas())
        .param("reservasExpiradas", delta.reservasExpiradas())
        .param("reservasCanceladas", delta.reservasCanceladas())
        .param("pedidosPagos", delta.pedidosPagos())
        .update();
  }

  @Override
  public void incrementarSetor(
      UUID eventoId, UUID setorId, Instant janelaInicio, int lugaresVendidos) {
    jdbc.sql(
            """
            INSERT INTO metrica_setor_janela (setor_id, janela_inicio, evento_id, lugares_vendidos)
            VALUES (:setorId, :janelaInicio, :eventoId, :lugaresVendidos)
            ON CONFLICT (setor_id, janela_inicio) DO UPDATE SET
              lugares_vendidos = metrica_setor_janela.lugares_vendidos + EXCLUDED.lugares_vendidos
            """)
        .param("setorId", setorId)
        .param("janelaInicio", Timestamp.from(janelaInicio))
        .param("eventoId", eventoId)
        .param("lugaresVendidos", lugaresVendidos)
        .update();
  }

  @Override
  public Optional<MetricaJanela> buscarJanela(UUID eventoId, Instant janelaInicio) {
    return jdbc.sql(
            """
            SELECT evento_id, janela_inicio, visitas, ingressos_vendidos, receita,
                   reservas_criadas, reservas_expiradas, reservas_canceladas, pedidos_pagos
            FROM metrica_janela
            WHERE evento_id = :eventoId AND janela_inicio = :janelaInicio
            """)
        .param("eventoId", eventoId)
        .param("janelaInicio", Timestamp.from(janelaInicio))
        .query(JdbcMetricasRepository::mapJanela)
        .optional();
  }

  @Override
  public List<MetricaJanela> listarJanelas(UUID eventoId, Instant de, Instant ate) {
    StringBuilder sql =
        new StringBuilder(
            """
            SELECT evento_id, janela_inicio, visitas, ingressos_vendidos, receita,
                   reservas_criadas, reservas_expiradas, reservas_canceladas, pedidos_pagos
            FROM metrica_janela
            WHERE evento_id = :eventoId
            """);
    if (de != null) {
      sql.append(" AND janela_inicio >= :de");
    }
    if (ate != null) {
      sql.append(" AND janela_inicio < :ate");
    }
    sql.append(" ORDER BY janela_inicio ASC");

    JdbcClient.StatementSpec spec = jdbc.sql(sql.toString()).param("eventoId", eventoId);
    if (de != null) {
      spec = spec.param("de", Timestamp.from(de));
    }
    if (ate != null) {
      spec = spec.param("ate", Timestamp.from(ate));
    }
    return spec.query(JdbcMetricasRepository::mapJanela).list();
  }

  @Override
  public List<OcupacaoSetor> listarOcupacaoSetores(UUID eventoId) {
    return jdbc.sql(
            """
            WITH vendas AS (
              SELECT setor_id, COALESCE(SUM(lugares_vendidos), 0)::int AS vendidos
              FROM metrica_setor_janela
              WHERE evento_id = :eventoId
              GROUP BY setor_id
            ),
            refs AS (
              SELECT setor_id, nome, capacidade
              FROM setor_ref
              WHERE evento_id = :eventoId
            )
            SELECT COALESCE(r.setor_id, v.setor_id) AS setor_id,
                   COALESCE(r.nome, '') AS nome,
                   COALESCE(r.capacidade, 0) AS capacidade,
                   COALESCE(v.vendidos, 0) AS lugares_vendidos
            FROM refs r
            FULL OUTER JOIN vendas v ON r.setor_id = v.setor_id
            ORDER BY nome ASC, setor_id ASC
            """)
        .param("eventoId", eventoId)
        .query(
            (rs, rowNum) ->
                new OcupacaoSetor(
                    rs.getObject("setor_id", UUID.class),
                    rs.getString("nome"),
                    rs.getInt("capacidade"),
                    rs.getInt("lugares_vendidos")))
        .list();
  }

  private static MetricaJanela mapJanela(ResultSet rs, int rowNum) throws SQLException {
    return new MetricaJanela(
        rs.getObject("evento_id", UUID.class),
        rs.getTimestamp("janela_inicio").toInstant(),
        rs.getInt("visitas"),
        rs.getInt("ingressos_vendidos"),
        rs.getBigDecimal("receita"),
        rs.getInt("reservas_criadas"),
        rs.getInt("reservas_expiradas"),
        rs.getInt("reservas_canceladas"),
        rs.getInt("pedidos_pagos"));
  }
}
