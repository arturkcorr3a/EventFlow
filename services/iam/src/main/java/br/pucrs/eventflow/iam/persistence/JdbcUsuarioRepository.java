package br.pucrs.eventflow.iam.persistence;

import br.pucrs.eventflow.iam.application.UsuarioRepository;
import br.pucrs.eventflow.iam.domain.EstadoUsuario;
import br.pucrs.eventflow.iam.domain.Usuario;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** User profiles in the {@code usuario} table of {@code iam_db}. */
@Repository
class JdbcUsuarioRepository implements UsuarioRepository {

  private static final String COLUMNS = "id, keycloak_id, nome, email, estado, criado_em";

  private final JdbcClient jdbc;

  JdbcUsuarioRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<Usuario> findByKeycloakId(UUID keycloakId) {
    return jdbc.sql("SELECT " + COLUMNS + " FROM usuario WHERE keycloak_id = :keycloakId")
        .param("keycloakId", keycloakId)
        .query(JdbcUsuarioRepository::toUsuario)
        .optional();
  }

  @Override
  public Usuario save(Usuario usuario) {
    // A single statement, so two concurrent first accesses of the same user cannot create two rows:
    // the second one updates the row of the first and gets its id and creation instant back.
    return jdbc.sql(
            """
            INSERT INTO usuario (id, keycloak_id, nome, email, estado, criado_em)
            VALUES (:id, :keycloakId, :nome, :email, :estado, :criadoEm)
            ON CONFLICT (keycloak_id) DO UPDATE SET nome = EXCLUDED.nome, email = EXCLUDED.email
            RETURNING id, keycloak_id, nome, email, estado, criado_em
            """)
        .param("id", usuario.id())
        .param("keycloakId", usuario.keycloakId())
        .param("nome", usuario.nome())
        .param("email", usuario.email())
        .param("estado", usuario.estado().name())
        .param("criadoEm", usuario.criadoEm().atOffset(ZoneOffset.UTC))
        .query(JdbcUsuarioRepository::toUsuario)
        .single();
  }

  @Override
  public boolean updateEstado(UUID keycloakId, EstadoUsuario estado) {
    return jdbc.sql("UPDATE usuario SET estado = :estado WHERE keycloak_id = :keycloakId")
            .param("estado", estado.name())
            .param("keycloakId", keycloakId)
            .update()
        > 0;
  }

  private static Usuario toUsuario(ResultSet row, int rowNumber) throws SQLException {
    return new Usuario(
        row.getObject("id", UUID.class),
        row.getObject("keycloak_id", UUID.class),
        row.getString("nome"),
        row.getString("email"),
        EstadoUsuario.valueOf(row.getString("estado")),
        row.getObject("criado_em", OffsetDateTime.class).toInstant());
  }
}
