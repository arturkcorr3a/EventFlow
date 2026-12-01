package br.pucrs.eventflow.emissao.persistence;

import br.pucrs.eventflow.emissao.application.MensagemOutbox;
import br.pucrs.eventflow.emissao.application.NovaMensagem;
import br.pucrs.eventflow.emissao.application.OutboxRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** The {@code outbox} table of {@code emissao_db} (US-34, design D6, as in the Inventário). */
@Repository
class JdbcOutboxRepository implements OutboxRepository {

  private final JdbcClient jdbc;
  private final JsonMapper json;

  JdbcOutboxRepository(JdbcClient jdbc, JsonMapper json) {
    this.jdbc = jdbc;
    this.json = json;
  }

  @Override
  public void registrar(NovaMensagem m, Instant agora) {
    jdbc.sql(
            """
            INSERT INTO outbox (id, agregado_tipo, agregado_id, tipo_evento, payload, criado_em)
            VALUES (:id, :tipo, :agregado, :evento, CAST(:payload AS jsonb), :criadoEm)
            """)
        .param("id", UUID.randomUUID())
        .param("tipo", m.agregadoTipo())
        .param("agregado", m.agregadoId())
        .param("evento", m.tipoEvento())
        .param("payload", json.writeValueAsString(m.payload()))
        .param("criadoEm", agora.atOffset(ZoneOffset.UTC))
        .update();
  }

  @Override
  public List<MensagemOutbox> reservarPendentes(int limite) {
    return jdbc.sql(
            """
            SELECT id, sequencia, agregado_tipo, agregado_id, tipo_evento, payload::text AS payload,
                   criado_em
            FROM outbox WHERE publicado_em IS NULL
            ORDER BY sequencia LIMIT :limite FOR UPDATE SKIP LOCKED
            """)
        .param("limite", limite)
        .query(
            (r, row) ->
                new MensagemOutbox(
                    r.getObject("id", UUID.class),
                    r.getLong("sequencia"),
                    r.getString("agregado_tipo"),
                    r.getObject("agregado_id", UUID.class),
                    r.getString("tipo_evento"),
                    r.getString("payload"),
                    r.getObject("criado_em", OffsetDateTime.class).toInstant()))
        .list();
  }

  @Override
  public void marcarPublicada(UUID id, Instant em) {
    jdbc.sql("UPDATE outbox SET publicado_em = :em WHERE id = :id")
        .param("id", id)
        .param("em", em.atOffset(ZoneOffset.UTC))
        .update();
  }
}
