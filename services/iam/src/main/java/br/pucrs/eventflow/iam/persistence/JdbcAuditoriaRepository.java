package br.pucrs.eventflow.iam.persistence;

import br.pucrs.eventflow.iam.application.AuditoriaFiltro;
import br.pucrs.eventflow.iam.application.AuditoriaRepository;
import br.pucrs.eventflow.iam.application.EventFeed;
import br.pucrs.eventflow.iam.application.Pagina;
import br.pucrs.eventflow.iam.application.RegistroAuditoria;
import br.pucrs.eventflow.iam.domain.AuditoriaCredencial;
import br.pucrs.eventflow.iam.domain.TipoAuditoria;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The audit trail in {@code auditoria_credencial} and the read positions in {@code
 * auditoria_cursor} (design D3, D5 and D6 of US-17). The table refuses updates and deletes by
 * itself; this class only inserts and reads.
 */
@Repository
class JdbcAuditoriaRepository implements AuditoriaRepository {

  private static final TypeReference<Map<String, Object>> DETAILS = new TypeReference<>() {};

  /**
   * E-mail shown for a record: the profile's, else the one of the event, else the latest one seen
   * for the same account in other records (role changes and blocks carry no e-mail).
   */
  private static final String EMAIL =
      """
      COALESCE(u.email, a.detalhes ->> 'email',
               (SELECT x.detalhes ->> 'email' FROM auditoria_credencial x
                 WHERE x.keycloak_id = a.keycloak_id AND x.detalhes ->> 'email' IS NOT NULL
                 ORDER BY x.ocorrido_em DESC LIMIT 1))
      """;

  private final JdbcClient jdbc;
  private final JsonMapper json;

  JdbcAuditoriaRepository(JdbcClient jdbc, JsonMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  public boolean append(AuditoriaCredencial registro) {
    return jdbc.sql(
                """
                INSERT INTO auditoria_credencial
                    (id, usuario_id, keycloak_id, tipo, ip, detalhes, ocorrido_em,
                     keycloak_evento_id)
                VALUES (:id,
                        (SELECT id FROM usuario WHERE keycloak_id = :keycloakId),
                        :keycloakId, :tipo,
                        auditoria_credencial_ip(CAST(:ip AS text)),
                        CAST(:detalhes AS jsonb), :ocorridoEm, :eventoId)
                ON CONFLICT (keycloak_evento_id) DO NOTHING
                """)
            .param("id", UUID.randomUUID())
            .param("keycloakId", registro.keycloakId(), Types.OTHER)
            .param("tipo", registro.tipo().name())
            .param("ip", registro.ip(), Types.VARCHAR)
            .param("detalhes", json.writeValueAsString(registro.detalhes()))
            .param("ocorridoEm", registro.ocorridoEm().atOffset(ZoneOffset.UTC))
            .param("eventoId", registro.keycloakEventoId())
            .update()
        == 1;
  }

  @Override
  public Optional<Instant> cursor(EventFeed feed) {
    return jdbc.sql("SELECT ultimo_evento_em FROM auditoria_cursor WHERE fonte = :fonte")
        .param("fonte", feed.name())
        .query((row, rowNumber) -> row.getObject("ultimo_evento_em", OffsetDateTime.class))
        .optional()
        .map(OffsetDateTime::toInstant);
  }

  @Override
  public void advanceCursor(EventFeed feed, Instant ultimoEventoEm) {
    jdbc.sql(
            """
            INSERT INTO auditoria_cursor (fonte, ultimo_evento_em, atualizado_em)
            VALUES (:fonte, :ultimoEventoEm, now())
            ON CONFLICT (fonte) DO UPDATE
               SET ultimo_evento_em = GREATEST(auditoria_cursor.ultimo_evento_em,
                                               EXCLUDED.ultimo_evento_em),
                   atualizado_em = EXCLUDED.atualizado_em
            """)
        .param("fonte", feed.name())
        .param("ultimoEventoEm", ultimoEventoEm.atOffset(ZoneOffset.UTC))
        .update();
  }

  @Override
  public Pagina<RegistroAuditoria> search(AuditoriaFiltro filtro, int page, int size) {
    Map<String, Object> params = new LinkedHashMap<>();
    String where = where(filtro, params);
    String from =
        " FROM auditoria_credencial a LEFT JOIN usuario u ON u.keycloak_id = a.keycloak_id";
    long total =
        jdbc.sql("SELECT count(*)" + from + where).params(params).query(Long.class).single();
    List<RegistroAuditoria> itens =
        jdbc.sql(
                "SELECT a.id, a.tipo, a.ocorrido_em, host(a.ip) AS ip,"
                    + " COALESCE(a.usuario_id, u.id) AS usuario_id, a.keycloak_id, "
                    + EMAIL
                    + " AS email, CAST(a.detalhes AS text) AS detalhes"
                    + from
                    + where
                    + " ORDER BY a.ocorrido_em DESC, a.id LIMIT :limit OFFSET :offset")
            .params(params)
            .param("limit", size)
            .param("offset", (long) page * size)
            .query(this::toRegistro)
            .list();
    return new Pagina<>(itens, total, page, size);
  }

  /** The WHERE clause of the criteria; values always go as parameters, never in the text. */
  private static String where(AuditoriaFiltro filtro, Map<String, Object> params) {
    StringBuilder where = new StringBuilder(" WHERE TRUE");
    if (filtro.tipo() != null) {
      where.append(" AND a.tipo = :tipo");
      params.put("tipo", filtro.tipo().name());
    }
    if (filtro.de() != null) {
      where.append(" AND a.ocorrido_em >= :de");
      params.put("de", filtro.de().atOffset(ZoneOffset.UTC));
    }
    if (filtro.ate() != null) {
      where.append(" AND a.ocorrido_em < :ate");
      params.put("ate", filtro.ate().atOffset(ZoneOffset.UTC));
    }
    filtro
        .usuarioId()
        .ifPresent(
            id -> {
              where.append(
                  " AND (a.usuario_id = :usuarioId OR a.keycloak_id = :usuarioId"
                      + " OR u.id = :usuarioId)");
              params.put("usuarioId", id);
            });
    filtro
        .usuarioEmail()
        .ifPresent(
            email -> {
              // The typed e-mail, or any account known by it: from its profile, or from another
              // record that carried the e-mail (blocks and role changes carry none).
              where.append(
                  """

                   AND (lower(a.detalhes ->> 'email') = lower(:email)
                        OR a.keycloak_id IN (
                            SELECT keycloak_id FROM usuario WHERE lower(email) = lower(:email)
                            UNION
                            SELECT keycloak_id FROM auditoria_credencial
                             WHERE lower(detalhes ->> 'email') = lower(:email)
                               AND keycloak_id IS NOT NULL))
                  """);
              params.put("email", email);
            });
    return where.toString();
  }

  private RegistroAuditoria toRegistro(ResultSet row, int rowNumber) throws SQLException {
    return new RegistroAuditoria(
        row.getObject("id", UUID.class),
        TipoAuditoria.valueOf(row.getString("tipo")),
        row.getObject("ocorrido_em", OffsetDateTime.class).toInstant(),
        row.getString("ip"),
        row.getObject("usuario_id", UUID.class),
        row.getObject("keycloak_id", UUID.class),
        row.getString("email"),
        json.readValue(row.getString("detalhes"), DETAILS));
  }
}
