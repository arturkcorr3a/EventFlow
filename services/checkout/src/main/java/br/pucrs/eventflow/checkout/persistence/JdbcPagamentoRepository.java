package br.pucrs.eventflow.checkout.persistence;

import br.pucrs.eventflow.checkout.application.PagamentoRepository;
import br.pucrs.eventflow.checkout.domain.EstadoPagamento;
import br.pucrs.eventflow.checkout.domain.Pagamento;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Payment attempts in the {@code pagamento} table (US-30, {@code V6__pagamento.sql}). */
@Repository
class JdbcPagamentoRepository implements PagamentoRepository {

  private static final String COLUMNS =
      """
      SELECT id, pedido_id, estado, valor, gateway_transacao_id, motivo_recusa, iniciado_em,
             concluido_em, estornado_em
      FROM pagamento
      """;

  private final JdbcClient jdbc;

  JdbcPagamentoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(Pagamento pagamento) {
    jdbc.sql(
            """
            INSERT INTO pagamento (id, pedido_id, estado, valor, gateway_transacao_id,
                                   motivo_recusa, iniciado_em, concluido_em, estornado_em)
            VALUES (:id, :pedidoId, :estado, :valor, :transacao, :motivo, :iniciadoEm,
                    :concluidoEm, :estornadoEm)
            """)
        .param("id", pagamento.id())
        .param("pedidoId", pagamento.pedidoId())
        .param("estado", pagamento.estado().name())
        .param("valor", pagamento.valor())
        .param("transacao", pagamento.gatewayTransacaoId(), Types.VARCHAR)
        .param("motivo", pagamento.motivoRecusa(), Types.VARCHAR)
        .param("iniciadoEm", timestamp(pagamento.iniciadoEm()))
        .param("concluidoEm", timestamp(pagamento.concluidoEm()), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("estornadoEm", timestamp(pagamento.estornadoEm()), Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
  }

  @Override
  public Optional<Pagamento> lockById(UUID pagamentoId) {
    return jdbc.sql(COLUMNS + "WHERE id = :id FOR UPDATE")
        .param("id", pagamentoId)
        .query((row, rowNumber) -> toPagamento(row))
        .optional();
  }

  @Override
  public Optional<Pagamento> findById(UUID pagamentoId) {
    return jdbc.sql(COLUMNS + "WHERE id = :id")
        .param("id", pagamentoId)
        .query((row, rowNumber) -> toPagamento(row))
        .optional();
  }

  @Override
  public Optional<Pagamento> findByTransacaoId(String transacaoId) {
    return jdbc.sql(COLUMNS + "WHERE gateway_transacao_id = :transacao")
        .param("transacao", transacaoId)
        .query((row, rowNumber) -> toPagamento(row))
        .optional();
  }

  @Override
  public List<Pagamento> findByPedidoId(UUID pedidoId) {
    // Ties in iniciado_em are possible (same microsecond); the id keeps the order stable.
    return jdbc.sql(COLUMNS + "WHERE pedido_id = :pedidoId ORDER BY iniciado_em, id")
        .param("pedidoId", pedidoId)
        .query((row, rowNumber) -> toPagamento(row))
        .list();
  }

  @Override
  public List<Pagamento> findEstornosPendentes(int limite) {
    return jdbc.sql(
            COLUMNS + "WHERE estado = 'ESTORNO_PENDENTE' ORDER BY concluido_em, id LIMIT :limite")
        .param("limite", limite)
        .query((row, rowNumber) -> toPagamento(row))
        .list();
  }

  @Override
  public void update(Pagamento pagamento) {
    jdbc.sql(
            """
            UPDATE pagamento
            SET estado = :estado, gateway_transacao_id = :transacao, motivo_recusa = :motivo,
                concluido_em = :concluidoEm, estornado_em = :estornadoEm
            WHERE id = :id
            """)
        .param("id", pagamento.id())
        .param("estado", pagamento.estado().name())
        .param("transacao", pagamento.gatewayTransacaoId(), Types.VARCHAR)
        .param("motivo", pagamento.motivoRecusa(), Types.VARCHAR)
        .param("concluidoEm", timestamp(pagamento.concluidoEm()), Types.TIMESTAMP_WITH_TIMEZONE)
        .param("estornadoEm", timestamp(pagamento.estornadoEm()), Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
  }

  @Override
  public boolean concluirEstorno(Pagamento estornado) {
    return jdbc.sql(
                """
                UPDATE pagamento SET estado = :estado, estornado_em = :estornadoEm
                WHERE id = :id AND estado = 'ESTORNO_PENDENTE'
                """)
            .param("id", estornado.id())
            .param("estado", estornado.estado().name())
            .param("estornadoEm", timestamp(estornado.estornadoEm()), Types.TIMESTAMP_WITH_TIMEZONE)
            .update()
        == 1;
  }

  private static Pagamento toPagamento(ResultSet row) throws SQLException {
    return new Pagamento(
        row.getObject("id", UUID.class),
        row.getObject("pedido_id", UUID.class),
        EstadoPagamento.valueOf(row.getString("estado")),
        row.getBigDecimal("valor"),
        row.getString("gateway_transacao_id"),
        row.getString("motivo_recusa"),
        instant(row, "iniciado_em"),
        instant(row, "concluido_em"),
        instant(row, "estornado_em"));
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
  }

  private static Instant instant(ResultSet row, String column) throws SQLException {
    OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }
}
