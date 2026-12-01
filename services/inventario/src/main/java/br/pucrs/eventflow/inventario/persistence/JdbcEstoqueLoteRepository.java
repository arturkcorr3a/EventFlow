package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.EstoqueLoteRepository;
import br.pucrs.eventflow.inventario.domain.Lote;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Remaining quantity of the lots of US-20, locked and changed by the reservations (US-23). */
@Repository
class JdbcEstoqueLoteRepository implements EstoqueLoteRepository {

  private final JdbcClient jdbc;

  JdbcEstoqueLoteRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<Lote> lockBySetores(Collection<UUID> setorIds) {
    if (setorIds.isEmpty()) {
      return List.of();
    }
    // Locked after the seats and in a fixed order (US-23, design D2).
    return jdbc.sql(
            """
            SELECT id, setor_id, nome, ordem, preco, quantidade, quantidade_disponivel,
                   inicio_venda, fim_venda
            FROM lote
            WHERE setor_id IN (:ids)
            ORDER BY id
            FOR UPDATE
            """)
        .param("ids", setorIds)
        .query(
            (row, rowNumber) ->
                new Lote(
                    row.getObject("id", UUID.class),
                    row.getObject("setor_id", UUID.class),
                    row.getString("nome"),
                    row.getInt("ordem"),
                    row.getBigDecimal("preco"),
                    row.getInt("quantidade"),
                    row.getInt("quantidade_disponivel"),
                    row.getObject("inicio_venda", OffsetDateTime.class).toInstant(),
                    row.getObject("fim_venda", OffsetDateTime.class).toInstant()))
        .list();
  }

  @Override
  public void take(UUID loteId, int quantidade) {
    // Atomic decrement that never goes below zero (US-23, design D3); the table check is the last
    // barrier.
    int changed =
        jdbc.sql(
                """
                UPDATE lote SET quantidade_disponivel = quantidade_disponivel - :quantidade
                WHERE id = :id AND quantidade_disponivel >= :quantidade
                """)
            .param("quantidade", quantidade)
            .param("id", loteId)
            .update();
    if (changed != 1) {
      throw new IllegalStateException("batch " + loteId + " has fewer than " + quantidade);
    }
  }

  @Override
  public void giveBack(UUID loteId, int quantidade) {
    // The table check (quantidade_disponivel <= quantidade) refuses giving back more than was
    // taken.
    int changed =
        jdbc.sql(
                """
                UPDATE lote SET quantidade_disponivel = quantidade_disponivel + :quantidade
                WHERE id = :id
                """)
            .param("quantidade", quantidade)
            .param("id", loteId)
            .update();
    if (changed != 1) {
      throw new IllegalStateException("batch " + loteId + " not found");
    }
  }
}
