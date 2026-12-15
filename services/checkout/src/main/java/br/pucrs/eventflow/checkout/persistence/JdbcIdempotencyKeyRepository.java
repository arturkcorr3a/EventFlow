package br.pucrs.eventflow.checkout.persistence;

import br.pucrs.eventflow.checkout.application.IdempotencyKey;
import br.pucrs.eventflow.checkout.application.IdempotencyKeyRepository;
import br.pucrs.eventflow.checkout.application.StoredResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The {@code chave_idempotencia} table of {@code checkout_db} (US-28). Every change of an existing
 * row is conditional on the {@code criada_em} its caller read or wrote, so that two requests never
 * both own a key (design D4 and D5).
 */
@Repository
class JdbcIdempotencyKeyRepository implements IdempotencyKeyRepository {

  private static final String KEY =
      "cliente_id = :cliente AND operacao = :operacao AND chave = :chave";

  private final JdbcClient jdbc;

  JdbcIdempotencyKeyRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public boolean insertIfAbsent(
      IdempotencyKey key, String requestHash, Instant criadaEm, Instant expiraEm) {
    // ON CONFLICT waits for a concurrent insert of the same key and then does nothing.
    return keyed(
                """
                INSERT INTO chave_idempotencia
                    (cliente_id, operacao, chave, hash_corpo, estado, criada_em, expira_em)
                VALUES (:cliente, :operacao, :chave, :hash, 'EM_PROCESSAMENTO', :criadaEm, :expiraEm)
                ON CONFLICT (cliente_id, operacao, chave) DO NOTHING
                """,
                key)
            .param("hash", requestHash)
            .param("criadaEm", utc(criadaEm))
            .param("expiraEm", utc(expiraEm))
            .update()
        == 1;
  }

  @Override
  public Optional<StoredKey> find(IdempotencyKey key) {
    return keyed(
            "SELECT hash_corpo, estado, status_http, corpo_resposta::text AS corpo_resposta,"
                + " criada_em, expira_em FROM chave_idempotencia WHERE "
                + KEY,
            key)
        .query(
            (r, row) ->
                new StoredKey(
                    r.getString("hash_corpo"),
                    "CONCLUIDA".equals(r.getString("estado"))
                        ? new StoredResponse(r.getInt("status_http"), r.getString("corpo_resposta"))
                        : null,
                    r.getObject("criada_em", OffsetDateTime.class).toInstant(),
                    r.getObject("expira_em", OffsetDateTime.class).toInstant()))
        .optional();
  }

  @Override
  public boolean restart(
      IdempotencyKey key,
      Instant previousCriadaEm,
      String requestHash,
      Instant criadaEm,
      Instant expiraEm) {
    return keyed(
                """
                UPDATE chave_idempotencia
                SET hash_corpo = :hash, estado = 'EM_PROCESSAMENTO', status_http = NULL,
                    corpo_resposta = NULL, criada_em = :criadaEm, expira_em = :expiraEm
                WHERE %s AND criada_em = :anterior
                """
                    .formatted(KEY),
                key)
            .param("hash", requestHash)
            .param("criadaEm", utc(criadaEm))
            .param("expiraEm", utc(expiraEm))
            .param("anterior", utc(previousCriadaEm))
            .update()
        == 1;
  }

  @Override
  public boolean complete(IdempotencyKey key, Instant claimedAt, StoredResponse response) {
    return keyed(
                """
                UPDATE chave_idempotencia
                SET estado = 'CONCLUIDA', status_http = :status,
                    corpo_resposta = CAST(:corpo AS jsonb)
                WHERE %s AND estado = 'EM_PROCESSAMENTO' AND criada_em = :marca
                """
                    .formatted(KEY),
                key)
            .param("status", response.status())
            .param("corpo", response.body())
            .param("marca", utc(claimedAt))
            .update()
        == 1;
  }

  @Override
  public boolean release(IdempotencyKey key, Instant claimedAt) {
    return keyed(
                "DELETE FROM chave_idempotencia WHERE "
                    + KEY
                    + " AND estado = 'EM_PROCESSAMENTO' AND criada_em = :marca",
                key)
            .param("marca", utc(claimedAt))
            .update()
        == 1;
  }

  @Override
  public int deleteExpired(Instant now) {
    return jdbc.sql("DELETE FROM chave_idempotencia WHERE expira_em <= :agora")
        .param("agora", utc(now))
        .update();
  }

  private JdbcClient.StatementSpec keyed(String sql, IdempotencyKey key) {
    return jdbc.sql(sql)
        .param("cliente", key.clienteId())
        .param("operacao", key.operacao().name())
        .param("chave", key.chave());
  }

  private static OffsetDateTime utc(Instant instant) {
    return instant.atOffset(ZoneOffset.UTC);
  }
}
