package br.pucrs.eventflow.iam.persistence;

import br.pucrs.eventflow.iam.application.CnpjDuplicadoException;
import br.pucrs.eventflow.iam.application.OrganizadorComResponsavel;
import br.pucrs.eventflow.iam.application.OrganizadorRepository;
import br.pucrs.eventflow.iam.application.Pagina;
import br.pucrs.eventflow.iam.application.Responsavel;
import br.pucrs.eventflow.iam.application.SolicitacaoExistenteException;
import br.pucrs.eventflow.iam.domain.Cnpj;
import br.pucrs.eventflow.iam.domain.EstadoOrganizador;
import br.pucrs.eventflow.iam.domain.Organizador;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Accreditation requests in the {@code organizador} table of {@code iam_db}. */
@Repository
class JdbcOrganizadorRepository implements OrganizadorRepository {

  /** Unique constraints named by PostgreSQL after V3__organizador.sql. */
  private static final String CNPJ_CONSTRAINT = "organizador_cnpj_key";

  private static final String USUARIO_CONSTRAINT = "organizador_usuario_id_key";

  private static final String SELECT =
      """
      SELECT o.id, o.usuario_id, o.razao_social, o.cnpj, o.contato, o.estado,
             o.solicitado_em, o.decidido_em, u.keycloak_id, u.nome, u.email
        FROM organizador o
        JOIN usuario u ON u.id = o.usuario_id
      """;

  private final JdbcClient jdbc;

  JdbcOrganizadorRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(Organizador organizador) {
    try {
      jdbc.sql(
              """
              INSERT INTO organizador
                (id, usuario_id, razao_social, cnpj, contato, estado, solicitado_em, decidido_em)
              VALUES
                (:id, :usuarioId, :razaoSocial, :cnpj, :contato, :estado, :solicitadoEm,
                 :decididoEm)
              """)
          .param("id", organizador.id())
          .param("usuarioId", organizador.usuarioId())
          .param("razaoSocial", organizador.razaoSocial())
          .param("cnpj", organizador.cnpj().value())
          .param("contato", organizador.contato())
          .param("estado", organizador.estado().name())
          .param("solicitadoEm", timestamp(organizador.solicitadoEm()))
          .param("decididoEm", timestamp(organizador.decididoEm()))
          .update();
    } catch (DuplicateKeyException e) {
      String message = String.valueOf(e.getMessage());
      if (message.contains(CNPJ_CONSTRAINT)) {
        throw new CnpjDuplicadoException("CNPJ already requested: " + organizador.cnpj().value());
      }
      if (message.contains(USUARIO_CONSTRAINT)) {
        throw new SolicitacaoExistenteException(
            "User " + organizador.usuarioId() + " already has a request");
      }
      throw e;
    }
  }

  @Override
  public boolean existsByCnpj(Cnpj cnpj) {
    return jdbc.sql("SELECT EXISTS (SELECT 1 FROM organizador WHERE cnpj = :cnpj)")
        .param("cnpj", cnpj.value())
        .query(Boolean.class)
        .single();
  }

  @Override
  public Optional<OrganizadorComResponsavel> findById(UUID id) {
    return jdbc.sql(SELECT + " WHERE o.id = :id")
        .param("id", id)
        .query(JdbcOrganizadorRepository::toOrganizador)
        .optional();
  }

  @Override
  public Optional<OrganizadorComResponsavel> findByKeycloakId(UUID keycloakId) {
    return jdbc.sql(SELECT + " WHERE u.keycloak_id = :keycloakId")
        .param("keycloakId", keycloakId)
        .query(JdbcOrganizadorRepository::toOrganizador)
        .optional();
  }

  @Override
  public boolean updateDecision(Organizador decided, EstadoOrganizador expected) {
    // Conditional on the state read before the identity provider was called (design D4 of US-15):
    // of two concurrent decisions on the same request, only one is stored.
    int updated =
        jdbc.sql(
                """
                UPDATE organizador SET estado = :estado, decidido_em = :decididoEm
                 WHERE id = :id AND estado = :expected
                """)
            .param("estado", decided.estado().name())
            .param("decididoEm", timestamp(decided.decididoEm()))
            .param("id", decided.id())
            .param("expected", expected.name())
            .update();
    return updated == 1;
  }

  @Override
  public Pagina<OrganizadorComResponsavel> list(EstadoOrganizador estado, int page, int size) {
    String where = estado == null ? "" : " WHERE o.estado = :estado";
    JdbcClient.StatementSpec count = jdbc.sql("SELECT count(*) FROM organizador o" + where);
    JdbcClient.StatementSpec select =
        jdbc.sql(SELECT + where + " ORDER BY o.solicitado_em, o.id LIMIT :limit OFFSET :offset")
            .param("limit", size)
            .param("offset", (long) page * size);
    if (estado != null) {
      count = count.param("estado", estado.name());
      select = select.param("estado", estado.name());
    }
    long total = count.query(Long.class).single();
    List<OrganizadorComResponsavel> itens =
        select.query(JdbcOrganizadorRepository::toOrganizador).list();
    return new Pagina<>(itens, total, page, size);
  }

  private static OffsetDateTime timestamp(Instant instant) {
    return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
  }

  private static Instant instant(ResultSet row, String column) throws SQLException {
    OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }

  private static OrganizadorComResponsavel toOrganizador(ResultSet row, int rowNumber)
      throws SQLException {
    Organizador organizador =
        new Organizador(
            row.getObject("id", UUID.class),
            row.getObject("usuario_id", UUID.class),
            row.getString("razao_social"),
            new Cnpj(row.getString("cnpj")),
            row.getString("contato"),
            EstadoOrganizador.valueOf(row.getString("estado")),
            instant(row, "solicitado_em"),
            instant(row, "decidido_em"));
    Responsavel responsavel =
        new Responsavel(
            row.getObject("keycloak_id", UUID.class),
            row.getString("nome"),
            row.getString("email"));
    return new OrganizadorComResponsavel(organizador, responsavel);
  }
}
