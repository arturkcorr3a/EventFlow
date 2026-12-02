package br.pucrs.eventflow.emissao.persistence;

import br.pucrs.eventflow.emissao.application.NotificacaoRepository;
import br.pucrs.eventflow.emissao.domain.CanalNotificacao;
import br.pucrs.eventflow.emissao.domain.EstadoNotificacao;
import br.pucrs.eventflow.emissao.domain.Notificacao;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code notificacao} table of {@code emissao_db} (US-36, design D3 and D4). */
@Repository
class JdbcNotificacaoRepository implements NotificacaoRepository {

  private static final String COLUMNS =
      """
      id, pedido_id, canal, destinatario, estado, tentativas, ultimo_erro, criada_em,
      proxima_tentativa_em, enviada_em
      """;

  private final JdbcClient jdbc;

  JdbcNotificacaoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean registrar(Notificacao n) {
    return jdbc.sql(
                """
                INSERT INTO notificacao (
                    id, pedido_id, canal, destinatario, estado, tentativas, criada_em,
                    proxima_tentativa_em)
                VALUES (:id, :pedido, :canal, :destinatario, :estado, :tentativas, :criadaEm,
                    :proxima)
                ON CONFLICT (pedido_id, canal) DO NOTHING
                """)
            .param("id", n.id())
            .param("pedido", n.pedidoId())
            .param("canal", n.canal().name())
            .param("destinatario", n.destinatario())
            .param("estado", n.estado().name())
            .param("tentativas", n.tentativas())
            .param("criadaEm", utc(n.criadaEm()))
            .param("proxima", utc(n.proximaTentativaEm()))
            .update()
        == 1;
  }

  @Override
  public Optional<Notificacao> travarProximaVencida(Instant agora) {
    String due =
        """
        FROM notificacao
        WHERE estado = 'PENDENTE' AND proxima_tentativa_em <= :agora
        ORDER BY proxima_tentativa_em
        LIMIT 1
        FOR UPDATE SKIP LOCKED
        """;
    return jdbc.sql("SELECT " + COLUMNS + due)
        .param("agora", utc(agora))
        .query(JdbcNotificacaoRepository::toNotificacao)
        .optional();
  }

  @Override
  public void atualizar(Notificacao n) {
    jdbc.sql(
            """
            UPDATE notificacao
            SET estado = :estado, tentativas = :tentativas, ultimo_erro = :erro,
                proxima_tentativa_em = :proxima, enviada_em = :enviadaEm
            WHERE id = :id
            """)
        .param("estado", n.estado().name())
        .param("tentativas", n.tentativas())
        .param("erro", n.ultimoErro(), Types.VARCHAR)
        .param("proxima", utc(n.proximaTentativaEm()))
        .param(
            "enviadaEm",
            n.enviadaEm() == null ? null : utc(n.enviadaEm()),
            Types.TIMESTAMP_WITH_TIMEZONE)
        .param("id", n.id())
        .update();
  }

  @Override
  public Optional<Notificacao> buscarPorPedido(UUID pedidoId) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM notificacao WHERE pedido_id = :pedido")
        .param("pedido", pedidoId)
        .query(JdbcNotificacaoRepository::toNotificacao)
        .optional();
  }

  private static Notificacao toNotificacao(ResultSet row, int rowNumber) throws SQLException {
    OffsetDateTime enviada = row.getObject("enviada_em", OffsetDateTime.class);
    return new Notificacao(
        row.getObject("id", UUID.class),
        row.getObject("pedido_id", UUID.class),
        CanalNotificacao.valueOf(row.getString("canal")),
        row.getString("destinatario"),
        EstadoNotificacao.valueOf(row.getString("estado")),
        row.getInt("tentativas"),
        row.getString("ultimo_erro"),
        row.getObject("criada_em", OffsetDateTime.class).toInstant(),
        row.getObject("proxima_tentativa_em", OffsetDateTime.class).toInstant(),
        enviada == null ? null : enviada.toInstant());
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }
}
