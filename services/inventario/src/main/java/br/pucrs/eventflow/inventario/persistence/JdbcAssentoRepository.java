package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.AssentoRepository;
import br.pucrs.eventflow.inventario.domain.Assento;
import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.Setor;
import br.pucrs.eventflow.inventario.domain.TipoSetor;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Sectors and seats of the maps of US-19, with the locks of the reservations (US-23). */
@Repository
class JdbcAssentoRepository implements AssentoRepository {

  private final JdbcClient jdbc;

  JdbcAssentoRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Setor> findSetores(Collection<UUID> setorIds) {
    if (setorIds.isEmpty()) {
      return List.of();
    }
    return jdbc.sql("SELECT id, evento_id, tipo FROM setor WHERE id IN (:ids)")
        .param("ids", setorIds)
        .query(
            (row, rowNumber) ->
                new Setor(
                    row.getObject("id", UUID.class),
                    row.getObject("evento_id", UUID.class),
                    TipoSetor.valueOf(row.getString("tipo"))))
        .list();
  }

  @Override
  public List<Assento> findAssentos(Collection<UUID> assentoIds) {
    return selectAssentos(assentoIds, "", "");
  }

  @Override
  public List<Assento> tryLockAssentos(Collection<UUID> assentoIds) {
    // SKIP LOCKED: a seat held by a concurrent reservation is left out at once, so the losers of a
    // dispute answer 409 without holding a connection while they wait (US-23, design D1).
    // Only free seats are locked: a reservation never holds a RESERVADO seat while it waits for the
    // batches, which the expiration (US-24) locks after those seats, so the two never deadlock.
    return selectAssentos(assentoIds, "AND a.estado = 'LIVRE'", "FOR UPDATE OF a SKIP LOCKED");
  }

  @Override
  public List<Assento> lockAssentos(Collection<UUID> assentoIds) {
    return selectAssentos(assentoIds, "", "FOR UPDATE OF a");
  }

  private List<Assento> selectAssentos(Collection<UUID> assentoIds, String filter, String lock) {
    if (assentoIds.isEmpty()) {
      return List.of();
    }
    // ORDER BY id takes the row locks in a fixed order (US-23, design D2).
    return jdbc.sql(
            """
            SELECT a.id, f.setor_id, s.evento_id, a.estado
            FROM assento a
            JOIN fila f ON f.id = a.fila_id
            JOIN setor s ON s.id = f.setor_id
            WHERE a.id IN (:ids)
            """
                + filter
                + "\nORDER BY a.id\n"
                + lock)
        .param("ids", assentoIds)
        .query(
            (row, rowNumber) ->
                new Assento(
                    row.getObject("id", UUID.class),
                    row.getObject("setor_id", UUID.class),
                    row.getObject("evento_id", UUID.class),
                    EstadoAssento.valueOf(row.getString("estado"))))
        .list();
  }

  @Override
  public void changeAssentos(Collection<UUID> assentoIds, EstadoAssento from, EstadoAssento to) {
    if (assentoIds.isEmpty()) {
      return;
    }
    // Conditional write: a seat that is no longer in `from` is not touched (US-23, design D1).
    int changed =
        jdbc.sql(
                """
                UPDATE assento SET estado = :to, versao = versao + 1
                WHERE id IN (:ids) AND estado = :from
                """)
            .param("to", to.name())
            .param("from", from.name())
            .param("ids", assentoIds)
            .update();
    if (changed != assentoIds.size()) {
      throw new IllegalStateException(
          "expected " + assentoIds.size() + " seats in " + from + ", changed " + changed);
    }
  }
}
