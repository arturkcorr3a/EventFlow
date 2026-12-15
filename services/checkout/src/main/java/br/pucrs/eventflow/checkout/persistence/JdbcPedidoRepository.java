package br.pucrs.eventflow.checkout.persistence;

import br.pucrs.eventflow.checkout.application.PedidoJaExisteException;
import br.pucrs.eventflow.checkout.application.PedidoRepository;
import br.pucrs.eventflow.checkout.domain.DadosCliente;
import br.pucrs.eventflow.checkout.domain.DadosEvento;
import br.pucrs.eventflow.checkout.domain.EstadoPedido;
import br.pucrs.eventflow.checkout.domain.ItemPedido;
import br.pucrs.eventflow.checkout.domain.MotivoTransicao;
import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Orders in the {@code pedido}, {@code item_pedido} and {@code historico_pedido} tables. */
@Repository
class JdbcPedidoRepository implements PedidoRepository {

  private static final String SELECT_PEDIDO =
      """
      SELECT id, cliente_id, cliente_nome, cliente_email, reserva_id, evento_id, evento_nome,
             evento_data_hora, evento_local, estado, valor_total, expira_em, versao, criado_em
      FROM pedido WHERE id = :id
      """;

  private final JdbcClient jdbc;

  JdbcPedidoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(Pedido pedido) {
    try {
      jdbc.sql(
              """
              INSERT INTO pedido (id, cliente_id, cliente_nome, cliente_email, reserva_id,
                                  evento_id, evento_nome, evento_data_hora, evento_local, estado,
                                  valor_total, expira_em, versao, criado_em)
              VALUES (:id, :clienteId, :clienteNome, :clienteEmail, :reservaId, :eventoId,
                      :eventoNome, :eventoDataHora, :eventoLocal, :estado, :valorTotal, :expiraEm,
                      :versao, :criadoEm)
              """)
          .param("id", pedido.id())
          .param("clienteId", pedido.cliente().id())
          .param("clienteNome", pedido.cliente().nome())
          .param("clienteEmail", pedido.cliente().email())
          .param("reservaId", pedido.reservaId())
          .param("eventoId", pedido.evento().id())
          .param("eventoNome", pedido.evento().nome())
          .param("eventoDataHora", toTimestamp(pedido.evento().dataHora()))
          .param("eventoLocal", pedido.evento().local())
          .param("estado", pedido.estado().name())
          .param("valorTotal", pedido.valorTotal())
          .param("expiraEm", toTimestamp(pedido.expiraEm()))
          .param("versao", pedido.versao())
          .param("criadoEm", toTimestamp(pedido.criadoEm()))
          .update();
    } catch (DuplicateKeyException e) {
      // Two creations for the same reservation at once: the unique reserva_id decides (design D3).
      throw new PedidoJaExisteException(pedido.reservaId());
    }
    for (ItemPedido item : pedido.itens()) {
      jdbc.sql(
              """
              INSERT INTO item_pedido (id, pedido_id, setor_id, setor_nome, assento_id,
                                       assento_rotulo, preco_unitario)
              VALUES (:id, :pedidoId, :setorId, :setorNome, :assentoId, :assentoRotulo,
                      :precoUnitario)
              """)
          .param("id", item.id())
          .param("pedidoId", pedido.id())
          .param("setorId", item.setorId())
          .param("setorNome", item.setorNome())
          .param("assentoId", item.assentoId(), Types.OTHER)
          .param("assentoRotulo", item.assentoRotulo(), Types.VARCHAR)
          .param("precoUnitario", item.precoUnitario())
          .update();
    }
  }

  @Override
  public Optional<Pedido> findById(UUID pedidoId) {
    return select(pedidoId, "");
  }

  @Override
  public Optional<Pedido> lockById(UUID pedidoId) {
    return select(pedidoId, "FOR UPDATE");
  }

  private Optional<Pedido> select(UUID pedidoId, String lock) {
    return jdbc.sql(SELECT_PEDIDO + lock)
        .param("id", pedidoId)
        .query((row, rowNumber) -> toPedido(row, items(pedidoId)))
        .optional();
  }

  @Override
  public boolean existsByReservaId(UUID reservaId) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM pedido WHERE reserva_id = :reservaId)")
        .param("reservaId", reservaId)
        .query(Boolean.class)
        .single();
  }

  @Override
  public Optional<UUID> findIdByReservaId(UUID reservaId) {
    return jdbc.sql("SELECT id FROM pedido WHERE reserva_id = :reservaId")
        .param("reservaId", reservaId)
        .query(UUID.class)
        .optional();
  }

  @Override
  public void updateEstado(Pedido pedido) {
    int changed =
        jdbc.sql(
                """
                UPDATE pedido SET estado = :estado, versao = versao + 1
                WHERE id = :id AND versao = :versao
                """)
            .param("estado", pedido.estado().name())
            .param("id", pedido.id())
            .param("versao", pedido.versao())
            .update();
    if (changed != 1) {
      throw new IllegalStateException("order " + pedido.id() + " changed in the meantime");
    }
  }

  @Override
  public void insertTransicao(TransicaoPedido transicao) {
    jdbc.sql(
            """
            INSERT INTO historico_pedido (id, pedido_id, estado_origem, estado_destino, aceita,
                                          motivo, ocorrido_em)
            VALUES (:id, :pedidoId, :origem, :destino, :aceita, :motivo, :ocorridoEm)
            """)
        .param("id", transicao.id())
        .param("pedidoId", transicao.pedidoId())
        .param("origem", transicao.origem().name())
        .param("destino", transicao.destino().name())
        .param("aceita", transicao.aceita())
        .param("motivo", transicao.motivo().name())
        .param("ocorridoEm", toTimestamp(transicao.ocorridoEm()))
        .update();
  }

  @Override
  public List<TransicaoPedido> findHistorico(UUID pedidoId) {
    // Ties in ocorrido_em are possible (same microsecond); the id keeps the order stable.
    return jdbc.sql(
            """
            SELECT id, pedido_id, estado_origem, estado_destino, aceita, motivo, ocorrido_em
            FROM historico_pedido WHERE pedido_id = :pedidoId
            ORDER BY ocorrido_em, id
            """)
        .param("pedidoId", pedidoId)
        .query(
            (row, rowNumber) ->
                new TransicaoPedido(
                    row.getObject("id", UUID.class),
                    row.getObject("pedido_id", UUID.class),
                    EstadoPedido.valueOf(row.getString("estado_origem")),
                    EstadoPedido.valueOf(row.getString("estado_destino")),
                    row.getBoolean("aceita"),
                    MotivoTransicao.valueOf(row.getString("motivo")),
                    toInstant(row, "ocorrido_em")))
        .list();
  }

  private List<ItemPedido> items(UUID pedidoId) {
    return jdbc.sql(
            """
            SELECT id, setor_id, setor_nome, assento_id, assento_rotulo, preco_unitario
            FROM item_pedido WHERE pedido_id = :pedidoId
            ORDER BY setor_id, assento_id NULLS LAST, id
            """)
        .param("pedidoId", pedidoId)
        .query(
            (row, rowNumber) ->
                new ItemPedido(
                    row.getObject("id", UUID.class),
                    row.getObject("setor_id", UUID.class),
                    row.getString("setor_nome"),
                    row.getObject("assento_id", UUID.class),
                    row.getString("assento_rotulo"),
                    row.getBigDecimal("preco_unitario")))
        .list();
  }

  private static Pedido toPedido(ResultSet row, List<ItemPedido> itens) throws SQLException {
    return new Pedido(
        row.getObject("id", UUID.class),
        row.getObject("reserva_id", UUID.class),
        new DadosCliente(
            row.getObject("cliente_id", UUID.class),
            row.getString("cliente_nome"),
            row.getString("cliente_email")),
        new DadosEvento(
            row.getObject("evento_id", UUID.class),
            row.getString("evento_nome"),
            toInstant(row, "evento_data_hora"),
            row.getString("evento_local")),
        EstadoPedido.valueOf(row.getString("estado")),
        row.getBigDecimal("valor_total"),
        toInstant(row, "expira_em"),
        row.getInt("versao"),
        toInstant(row, "criado_em"),
        itens);
  }

  private static OffsetDateTime toTimestamp(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private static Instant toInstant(ResultSet row, String column) throws SQLException {
    return row.getObject(column, OffsetDateTime.class).toInstant();
  }
}
