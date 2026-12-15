package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.LoteRepository;
import br.pucrs.eventflow.inventario.domain.Lote;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code lote} table of {@code inventario_db}. */
@Repository
class JdbcLoteRepository implements LoteRepository {

  private static final String COLUMNS =
      "l.id, l.setor_id, l.nome, l.ordem, l.preco, l.quantidade, l.quantidade_disponivel,"
          + " l.inicio_venda, l.fim_venda";

  private final JdbcClient jdbc;

  JdbcLoteRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<SetorDoLote> bloquearSetor(UUID eventoId, UUID setorId) {
    return jdbc.sql(
            "SELECT id, nome, capacidade FROM setor WHERE id = :s AND evento_id = :e FOR UPDATE")
        .param("s", setorId)
        .param("e", eventoId)
        .query(
            (r, n) ->
                new SetorDoLote(
                    r.getObject("id", UUID.class), r.getString("nome"), r.getInt("capacidade")))
        .optional();
  }

  @Override
  public List<Lote> lotesDoSetor(UUID setorId) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM lote l WHERE l.setor_id = :s ORDER BY l.inicio_venda")
        .param("s", setorId)
        .query(JdbcLoteRepository::toLote)
        .list();
  }

  @Override
  public Optional<LoteComSetor> buscar(UUID eventoId, UUID loteId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + ", s.nome AS setor_nome FROM lote l JOIN setor s ON s.id = l.setor_id"
                + " WHERE l.id = :l AND s.evento_id = :e")
        .param("l", loteId)
        .param("e", eventoId)
        .query((r, n) -> new LoteComSetor(toLote(r, n), r.getString("setor_nome")))
        .optional();
  }

  @Override
  public List<LoteComSetor> listarDoEvento(UUID eventoId) {
    return jdbc.sql(
            "SELECT "
                + COLUMNS
                + ", s.nome AS setor_nome FROM lote l JOIN setor s ON s.id = l.setor_id"
                + " WHERE s.evento_id = :e ORDER BY s.ordem, l.inicio_venda")
        .param("e", eventoId)
        .query((r, n) -> new LoteComSetor(toLote(r, n), r.getString("setor_nome")))
        .list();
  }

  @Override
  public void inserir(Lote l) {
    jdbc.sql(
            """
            INSERT INTO lote (id, setor_id, nome, ordem, preco, quantidade, quantidade_disponivel,
                              inicio_venda, fim_venda)
            VALUES (:id, :setor, :nome, :ordem, :preco, :quantidade, :disponivel, :inicio, :fim)
            """)
        .param("id", l.id())
        .param("setor", l.setorId())
        .param("nome", l.nome())
        .param("ordem", l.ordem())
        .param("preco", l.preco())
        .param("quantidade", l.quantidade())
        .param("disponivel", l.quantidadeDisponivel())
        .param("inicio", l.inicioVenda().atOffset(ZoneOffset.UTC))
        .param("fim", l.fimVenda().atOffset(ZoneOffset.UTC))
        .update();
  }

  @Override
  public void atualizar(Lote l) {
    jdbc.sql(
            """
            UPDATE lote SET nome = :nome, preco = :preco, quantidade = :quantidade,
                quantidade_disponivel = :disponivel, inicio_venda = :inicio, fim_venda = :fim
            WHERE id = :id
            """)
        .param("id", l.id())
        .param("nome", l.nome())
        .param("preco", l.preco())
        .param("quantidade", l.quantidade())
        .param("disponivel", l.quantidadeDisponivel())
        .param("inicio", l.inicioVenda().atOffset(ZoneOffset.UTC))
        .param("fim", l.fimVenda().atOffset(ZoneOffset.UTC))
        .update();
  }

  @Override
  public void remover(UUID loteId) {
    jdbc.sql("DELETE FROM lote WHERE id = :id").param("id", loteId).update();
  }

  @Override
  public void reordenar(UUID setorId) {
    jdbc.sql(
            """
            UPDATE lote SET ordem = ranked.posicao
            FROM (SELECT id, row_number() OVER (ORDER BY inicio_venda) AS posicao
                  FROM lote WHERE setor_id = :s) ranked
            WHERE lote.id = ranked.id
            """)
        .param("s", setorId)
        .update();
  }

  @Override
  public Map<UUID, Integer> somaPorSetor(UUID eventoId) {
    Map<UUID, Integer> somas = new HashMap<>();
    jdbc.sql(
            """
            SELECT l.setor_id, sum(l.quantidade) AS soma
            FROM lote l JOIN setor s ON s.id = l.setor_id
            WHERE s.evento_id = :e GROUP BY l.setor_id
            """)
        .param("e", eventoId)
        .query(
            (r, n) -> {
              somas.put(r.getObject("setor_id", UUID.class), r.getInt("soma"));
              return null;
            })
        .list();
    return somas;
  }

  private static Lote toLote(ResultSet r, int row) throws SQLException {
    return new Lote(
        r.getObject("id", UUID.class),
        r.getObject("setor_id", UUID.class),
        r.getString("nome"),
        r.getInt("ordem"),
        r.getObject("preco", BigDecimal.class),
        r.getInt("quantidade"),
        r.getInt("quantidade_disponivel"),
        r.getObject("inicio_venda", OffsetDateTime.class).toInstant(),
        r.getObject("fim_venda", OffsetDateTime.class).toInstant());
  }
}
