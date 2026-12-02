package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.ReservaRepository;
import br.pucrs.eventflow.inventario.domain.EstadoReserva;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reservations in the {@code reserva} and {@code reserva_item} tables. */
@Repository
class JdbcReservaRepository implements ReservaRepository {

  private final JdbcClient jdbc;

  JdbcReservaRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(Reserva reserva) {
    jdbc.sql(
            """
            INSERT INTO reserva (id, evento_id, cliente_id, estado, criada_em, expira_em,
                                 encerrada_em)
            VALUES (:id, :eventoId, :clienteId, :estado, :criadaEm, :expiraEm, :encerradaEm)
            """)
        .param("id", reserva.id())
        .param("eventoId", reserva.eventoId())
        .param("clienteId", reserva.clienteId())
        .param("estado", reserva.estado().name())
        .param("criadaEm", toTimestamp(reserva.criadaEm()))
        .param("expiraEm", toTimestamp(reserva.expiraEm()))
        .param("encerradaEm", toTimestamp(reserva.encerradaEm()), Types.TIMESTAMP_WITH_TIMEZONE)
        .update();
    for (ReservaItem item : reserva.itens()) {
      jdbc.sql(
              """
              INSERT INTO reserva_item (id, reserva_id, setor_id, lote_id, assento_id,
                                        preco_unitario)
              VALUES (:id, :reservaId, :setorId, :loteId, :assentoId, :precoUnitario)
              """)
          .param("id", item.id())
          .param("reservaId", reserva.id())
          .param("setorId", item.setorId())
          .param("loteId", item.loteId())
          .param("assentoId", item.assentoId(), Types.OTHER)
          .param("precoUnitario", item.precoUnitario())
          .update();
    }
  }

  @Override
  public Optional<Reserva> findById(UUID reservaId) {
    return selectById(reservaId, "");
  }

  @Override
  public Optional<Reserva> lockById(UUID reservaId) {
    // Waits for the expiration worker if it holds the row, then reads the state it left
    // (US-25, design D2).
    return selectById(reservaId, "FOR UPDATE");
  }

  private Optional<Reserva> selectById(UUID reservaId, String lock) {
    return jdbc.sql(
            """
            SELECT id, evento_id, cliente_id, estado, criada_em, expira_em, encerrada_em
            FROM reserva WHERE id = :id
            """
                + lock)
        .param("id", reservaId)
        .query((row, rowNumber) -> toReserva(row, items(reservaId)))
        .optional();
  }

  @Override
  public List<UUID> lockExpired(Instant now, int limit) {
    // SKIP LOCKED: several instances scan in parallel without expiring the same reservation twice
    // (US-24, design D1). The partial index of V7 serves the WHERE and the ORDER BY.
    return jdbc.sql(
            """
            SELECT id FROM reserva
            WHERE estado = 'ATIVA' AND expira_em <= :now
            ORDER BY expira_em
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """)
        .param("now", toTimestamp(now))
        .param("limit", limit)
        .query(UUID.class)
        .list();
  }

  @Override
  public void close(Reserva reserva) {
    int changed =
        jdbc.sql(
                """
                UPDATE reserva SET estado = :estado, encerrada_em = :encerradaEm
                WHERE id = :id AND estado = 'ATIVA'
                """)
            .param("estado", reserva.estado().name())
            .param("encerradaEm", toTimestamp(reserva.encerradaEm()), Types.TIMESTAMP_WITH_TIMEZONE)
            .param("id", reserva.id())
            .update();
    if (changed != 1) {
      throw new IllegalStateException("reservation " + reserva.id() + " is no longer active");
    }
  }

  @Override
  public void confirm(Reserva reserva) {
    if (reserva.estado() != EstadoReserva.CONFIRMADA) {
      throw new IllegalArgumentException("only a confirmed reservation is stored as confirmed");
    }
    int changed =
        jdbc.sql("UPDATE reserva SET estado = 'CONFIRMADA' WHERE id = :id AND estado = 'ATIVA'")
            .param("id", reserva.id())
            .update();
    if (changed != 1) {
      throw new IllegalStateException("reservation " + reserva.id() + " is no longer active");
    }
  }

  private List<ReservaItem> items(UUID reservaId) {
    return jdbc.sql(
            """
            SELECT id, setor_id, lote_id, assento_id, preco_unitario
            FROM reserva_item WHERE reserva_id = :reservaId
            ORDER BY setor_id, assento_id NULLS LAST, id
            """)
        .param("reservaId", reservaId)
        .query(
            (row, rowNumber) ->
                new ReservaItem(
                    row.getObject("id", UUID.class),
                    row.getObject("setor_id", UUID.class),
                    row.getObject("lote_id", UUID.class),
                    row.getObject("assento_id", UUID.class),
                    row.getBigDecimal("preco_unitario")))
        .list();
  }

  private static Reserva toReserva(ResultSet row, List<ReservaItem> itens) throws SQLException {
    return new Reserva(
        row.getObject("id", UUID.class),
        row.getObject("evento_id", UUID.class),
        row.getObject("cliente_id", UUID.class),
        EstadoReserva.valueOf(row.getString("estado")),
        toInstant(row, "criada_em"),
        toInstant(row, "expira_em"),
        toInstant(row, "encerrada_em"),
        itens);
  }

  static OffsetDateTime toTimestamp(Instant instant) {
    return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
  }

  static Instant toInstant(ResultSet row, String column) throws SQLException {
    OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
    return value == null ? null : value.toInstant();
  }
}
