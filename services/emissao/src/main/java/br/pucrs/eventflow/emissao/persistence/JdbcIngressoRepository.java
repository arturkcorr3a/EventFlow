package br.pucrs.eventflow.emissao.persistence;

import br.pucrs.eventflow.emissao.application.AssentoJaEmitidoException;
import br.pucrs.eventflow.emissao.application.IngressoRepository;
import br.pucrs.eventflow.emissao.domain.EstadoIngresso;
import br.pucrs.eventflow.emissao.domain.Ingresso;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code ingresso} table of {@code emissao_db} (US-34, design D5). */
@Repository
class JdbcIngressoRepository implements IngressoRepository {

  /** The unique index of one ticket per seat (V2__ingresso.sql). */
  static final String ASSENTO_CONSTRAINT = "ingresso_evento_assento_uk";

  private final JdbcClient jdbc;

  JdbcIngressoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void inserir(Ingresso i) {
    try {
      jdbc.sql(
              """
              INSERT INTO ingresso (
                  id, pedido_id, item_pedido_id, evento_id, setor_id, assento_id, cliente_id,
                  codigo, evento_nome, evento_data_hora, evento_local, setor_nome, assento_rotulo,
                  titular_nome, preco_unitario, qr_token, pdf_ref, estado, emitido_em)
              VALUES (
                  :id, :pedido, :item, :evento, :setor, :assento, :cliente,
                  :codigo, :eventoNome, :eventoDataHora, :eventoLocal, :setorNome, :assentoRotulo,
                  :titular, :preco, :qrToken, :pdfRef, :estado, :emitidoEm)
              """)
          .param("id", i.id())
          .param("pedido", i.pedidoId())
          .param("item", i.itemPedidoId())
          .param("evento", i.eventoId())
          .param("setor", i.setorId())
          .param("assento", i.assentoId(), Types.OTHER)
          .param("cliente", i.clienteId())
          .param("codigo", i.codigo())
          .param("eventoNome", i.eventoNome())
          .param("eventoDataHora", utc(i.eventoDataHora()))
          .param("eventoLocal", i.eventoLocal())
          .param("setorNome", i.setorNome())
          .param("assentoRotulo", i.assentoRotulo(), Types.VARCHAR)
          .param("titular", i.titularNome())
          .param("preco", i.precoUnitario())
          .param("qrToken", i.qrToken())
          .param("pdfRef", i.pdfRef())
          .param("estado", i.estado().name())
          .param("emitidoEm", utc(i.emitidoEm()))
          .update();
    } catch (DataIntegrityViolationException e) {
      if (String.valueOf(e.getMessage()).contains(ASSENTO_CONSTRAINT)) {
        throw new AssentoJaEmitidoException(
            "Seat " + i.assentoId() + " of event " + i.eventoId() + " already has a ticket", e);
      }
      throw e;
    }
  }

  @Override
  public boolean existeParaPedido(UUID pedidoId) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM ingresso WHERE pedido_id = :pedido)")
        .param("pedido", pedidoId)
        .query(Boolean.class)
        .single();
  }

  @Override
  public List<Ingresso> listarPorPedido(UUID pedidoId) {
    return jdbc.sql(
            """
            SELECT id, pedido_id, item_pedido_id, evento_id, setor_id, assento_id, cliente_id,
                   codigo, evento_nome, evento_data_hora, evento_local, setor_nome, assento_rotulo,
                   titular_nome, preco_unitario, qr_token, pdf_ref, estado, emitido_em
            FROM ingresso WHERE pedido_id = :pedido
            ORDER BY setor_nome, assento_rotulo NULLS LAST, codigo
            """)
        .param("pedido", pedidoId)
        .query(JdbcIngressoRepository::toIngresso)
        .list();
  }

  private static Ingresso toIngresso(ResultSet row, int rowNumber) throws SQLException {
    return new Ingresso(
        row.getObject("id", UUID.class),
        row.getObject("pedido_id", UUID.class),
        row.getObject("item_pedido_id", UUID.class),
        row.getObject("evento_id", UUID.class),
        row.getObject("setor_id", UUID.class),
        row.getObject("assento_id", UUID.class),
        row.getObject("cliente_id", UUID.class),
        row.getString("codigo"),
        row.getString("evento_nome"),
        row.getObject("evento_data_hora", OffsetDateTime.class).toInstant(),
        row.getString("evento_local"),
        row.getString("setor_nome"),
        row.getString("assento_rotulo"),
        row.getString("titular_nome"),
        row.getBigDecimal("preco_unitario"),
        row.getString("qr_token"),
        row.getString("pdf_ref"),
        EstadoIngresso.valueOf(row.getString("estado")),
        row.getObject("emitido_em", OffsetDateTime.class).toInstant());
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }
}
