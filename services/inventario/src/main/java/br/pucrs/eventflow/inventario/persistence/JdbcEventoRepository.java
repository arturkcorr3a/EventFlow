package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.EventoRepository;
import br.pucrs.eventflow.inventario.application.Pagina;
import br.pucrs.eventflow.inventario.domain.DadosEvento;
import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.Evento;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Events in the {@code evento} table of {@code inventario_db}. */
@Repository
class JdbcEventoRepository implements EventoRepository {

  private static final String COLUMNS =
      "id, organizador_usuario_id, nome, descricao, categoria, data_hora, local, cidade,"
          + " imagem_url, abertura_vendas_em, estado, criado_em";

  private final JdbcClient jdbc;

  JdbcEventoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void inserir(Evento e) {
    DadosEvento d = e.dados();
    jdbc.sql(
            """
            INSERT INTO evento (id, organizador_usuario_id, nome, descricao, categoria, data_hora,
                                local, cidade, imagem_url, abertura_vendas_em, estado, criado_em)
            VALUES (:id, :organizador, :nome, :descricao, :categoria, :dataHora,
                    :local, :cidade, :imagemUrl, :abertura, :estado, :criadoEm)
            """)
        .param("id", e.id())
        .param("organizador", e.organizadorUsuarioId())
        .param("nome", d.nome())
        .param("descricao", d.descricao())
        .param("categoria", d.categoria())
        .param("dataHora", utc(d.dataHora()))
        .param("local", d.local())
        .param("cidade", d.cidade())
        .param("imagemUrl", e.imagemUrl())
        .param("abertura", utc(d.aberturaVendasEm()))
        .param("estado", e.estado().name())
        .param("criadoEm", utc(e.criadoEm()))
        .update();
  }

  @Override
  public Optional<Evento> buscar(UUID id) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM evento WHERE id = :id")
        .param("id", id)
        .query(JdbcEventoRepository::toEvento)
        .optional();
  }

  @Override
  public void atualizar(Evento e) {
    DadosEvento d = e.dados();
    jdbc.sql(
            """
            UPDATE evento SET nome = :nome, descricao = :descricao, categoria = :categoria,
                data_hora = :dataHora, local = :local, cidade = :cidade, imagem_url = :imagemUrl,
                abertura_vendas_em = :abertura
            WHERE id = :id
            """)
        .param("id", e.id())
        .param("nome", d.nome())
        .param("descricao", d.descricao())
        .param("categoria", d.categoria())
        .param("dataHora", utc(d.dataHora()))
        .param("local", d.local())
        .param("cidade", d.cidade())
        .param("imagemUrl", e.imagemUrl())
        .param("abertura", utc(d.aberturaVendasEm()))
        .update();
  }

  @Override
  public boolean mudarEstado(UUID id, EstadoEvento de, EstadoEvento para) {
    return jdbc.sql("UPDATE evento SET estado = :para WHERE id = :id AND estado = :de")
            .param("id", id)
            .param("de", de.name())
            .param("para", para.name())
            .update()
        == 1;
  }

  @Override
  public Pagina<Evento> listarDoOrganizador(UUID organizador, int pagina, int tamanho) {
    long total =
        jdbc.sql("SELECT count(*) FROM evento WHERE organizador_usuario_id = :o")
            .param("o", organizador)
            .query(Long.class)
            .single();
    List<Evento> itens =
        jdbc.sql(
                "SELECT "
                    + COLUMNS
                    + " FROM evento WHERE organizador_usuario_id = :o"
                    + " ORDER BY criado_em DESC, id LIMIT :limit OFFSET :offset")
            .param("o", organizador)
            .param("limit", tamanho)
            .param("offset", (long) pagina * tamanho)
            .query(JdbcEventoRepository::toEvento)
            .list();
    return new Pagina<>(itens, total, pagina, tamanho);
  }

  @Override
  public Pagina<Evento> listarPublicados(int pagina, int tamanho) {
    long total =
        jdbc.sql("SELECT count(*) FROM evento WHERE estado = 'PUBLICADO'")
            .query(Long.class)
            .single();
    List<Evento> itens =
        jdbc.sql(
                "SELECT "
                    + COLUMNS
                    + " FROM evento WHERE estado = 'PUBLICADO'"
                    + " ORDER BY data_hora, id LIMIT :limit OFFSET :offset")
            .param("limit", tamanho)
            .param("offset", (long) pagina * tamanho)
            .query(JdbcEventoRepository::toEvento)
            .list();
    return new Pagina<>(itens, total, pagina, tamanho);
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }

  private static Evento toEvento(ResultSet r, int row) throws SQLException {
    return new Evento(
        r.getObject("id", UUID.class),
        r.getObject("organizador_usuario_id", UUID.class),
        new DadosEvento(
            r.getString("nome"),
            r.getString("descricao"),
            r.getString("categoria"),
            r.getObject("data_hora", OffsetDateTime.class).toInstant(),
            r.getString("local"),
            r.getString("cidade"),
            r.getObject("abertura_vendas_em", OffsetDateTime.class).toInstant()),
        r.getString("imagem_url"),
        EstadoEvento.valueOf(r.getString("estado")),
        r.getObject("criado_em", OffsetDateTime.class).toInstant());
  }
}
