package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.CatalogoRepository;
import br.pucrs.eventflow.inventario.application.EventoNoCatalogo;
import br.pucrs.eventflow.inventario.application.FiltroCatalogo;
import br.pucrs.eventflow.inventario.application.Pagina;
import br.pucrs.eventflow.inventario.domain.Lote;
import br.pucrs.eventflow.inventario.domain.TipoSetor;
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

/**
 * Queries of the public catalog over {@code evento}, {@code setor}, {@code assento} and {@code
 * lote}.
 */
@Repository
class JdbcCatalogoRepository implements CatalogoRepository {

  private static final String COLUNAS =
      "id, nome, descricao, categoria, data_hora, local, cidade, imagem_url, abertura_vendas_em";

  private final JdbcClient jdbc;

  JdbcCatalogoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Pagina<EventoNoCatalogo> buscar(FiltroCatalogo f, int pagina, int tamanho) {
    StringBuilder where = new StringBuilder("estado = 'PUBLICADO'");
    Map<String, Object> params = new HashMap<>();
    if (preenchido(f.q())) {
      where.append(" AND nome ILIKE :q ESCAPE '\\'");
      params.put("q", "%" + escapar(f.q().trim()) + "%");
    }
    if (preenchido(f.cidade())) {
      where.append(" AND lower(cidade) = lower(:cidade)");
      params.put("cidade", f.cidade().trim());
    }
    if (preenchido(f.categoria())) {
      where.append(" AND lower(categoria) = lower(:categoria)");
      params.put("categoria", f.categoria().trim());
    }
    if (f.de() != null) {
      where.append(" AND data_hora >= :de");
      params.put("de", f.de().atOffset(ZoneOffset.UTC));
    }
    if (f.ate() != null) {
      where.append(" AND data_hora < :ate");
      params.put("ate", f.ate().atOffset(ZoneOffset.UTC));
    }
    long total =
        jdbc.sql("SELECT count(*) FROM evento WHERE " + where)
            .params(params)
            .query(Long.class)
            .single();
    Map<String, Object> paginaParams = new HashMap<>(params);
    paginaParams.put("limit", tamanho);
    paginaParams.put("offset", (long) pagina * tamanho);
    List<EventoNoCatalogo> itens =
        jdbc.sql(
                "SELECT "
                    + COLUNAS
                    + " FROM evento WHERE "
                    + where
                    + " ORDER BY data_hora, id LIMIT :limit OFFSET :offset")
            .params(paginaParams)
            .query(JdbcCatalogoRepository::toEvento)
            .list();
    return new Pagina<>(itens, total, pagina, tamanho);
  }

  @Override
  public Optional<EventoNoCatalogo> evento(UUID id) {
    return jdbc.sql("SELECT " + COLUNAS + " FROM evento WHERE id = :id AND estado = 'PUBLICADO'")
        .param("id", id)
        .query(JdbcCatalogoRepository::toEvento)
        .optional();
  }

  @Override
  public List<SetorComLivres> setores(UUID eventoId) {
    return jdbc.sql(
            """
            SELECT s.id, s.nome, s.tipo, s.capacidade,
                   CASE WHEN s.tipo = 'NUMERADO' THEN
                     (SELECT count(*) FROM assento a JOIN fila f ON f.id = a.fila_id
                      WHERE f.setor_id = s.id AND a.estado = 'LIVRE')
                   END AS livres
            FROM setor s WHERE s.evento_id = :e ORDER BY s.ordem
            """)
        .param("e", eventoId)
        .query(
            (r, n) -> {
              long livres = r.getLong("livres");
              return new SetorComLivres(
                  r.getObject("id", UUID.class),
                  r.getString("nome"),
                  TipoSetor.valueOf(r.getString("tipo")),
                  r.getInt("capacidade"),
                  r.wasNull() ? null : (int) livres);
            })
        .list();
  }

  @Override
  public List<Lote> lotes(UUID eventoId) {
    return jdbc.sql(
            """
            SELECT l.id, l.setor_id, l.nome, l.ordem, l.preco, l.quantidade,
                   l.quantidade_disponivel, l.inicio_venda, l.fim_venda
            FROM lote l JOIN setor s ON s.id = l.setor_id WHERE s.evento_id = :e
            ORDER BY s.ordem, l.inicio_venda
            """)
        .param("e", eventoId)
        .query(
            (r, n) ->
                new Lote(
                    r.getObject("id", UUID.class),
                    r.getObject("setor_id", UUID.class),
                    r.getString("nome"),
                    r.getInt("ordem"),
                    r.getObject("preco", BigDecimal.class),
                    r.getInt("quantidade"),
                    r.getInt("quantidade_disponivel"),
                    r.getObject("inicio_venda", OffsetDateTime.class).toInstant(),
                    r.getObject("fim_venda", OffsetDateTime.class).toInstant()))
        .list();
  }

  private static boolean preenchido(String texto) {
    return texto != null && !texto.isBlank();
  }

  /** Makes {@code %}, {@code _} and the escape character itself plain text in an ILIKE pattern. */
  static String escapar(String texto) {
    return texto.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
  }

  private static EventoNoCatalogo toEvento(ResultSet r, int row) throws SQLException {
    return new EventoNoCatalogo(
        r.getObject("id", UUID.class),
        r.getString("nome"),
        r.getString("descricao"),
        r.getString("categoria"),
        r.getObject("data_hora", OffsetDateTime.class).toInstant(),
        r.getString("local"),
        r.getString("cidade"),
        r.getString("imagem_url"),
        r.getObject("abertura_vendas_em", OffsetDateTime.class).toInstant());
  }
}
