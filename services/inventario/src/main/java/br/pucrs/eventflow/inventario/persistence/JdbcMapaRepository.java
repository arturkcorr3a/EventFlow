package br.pucrs.eventflow.inventario.persistence;

import br.pucrs.eventflow.inventario.application.MapaRepository;
import br.pucrs.eventflow.inventario.application.SetorDoMapa;
import br.pucrs.eventflow.inventario.domain.EstadoAssento;
import br.pucrs.eventflow.inventario.domain.Mapa;
import br.pucrs.eventflow.inventario.domain.MapaAtual;
import br.pucrs.eventflow.inventario.domain.TipoSetor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The {@code setor}, {@code fila} and {@code assento} tables of {@code inventario_db}. */
@Repository
class JdbcMapaRepository implements MapaRepository {

  private final JdbcClient jdbc;
  private final JdbcTemplate template;

  JdbcMapaRepository(JdbcClient jdbc, JdbcTemplate template) {
    this.jdbc = jdbc;
    this.template = template;
  }

  @Override
  public MapaAtual carregarBloqueando(UUID eventoId) {
    // Serialises concurrent replacements of the same map and anything else that locks the event.
    jdbc.sql("SELECT id FROM evento WHERE id = :e FOR UPDATE")
        .param("e", eventoId)
        .query()
        .listOfRows();

    record Linha(
        UUID setorId,
        String setorNome,
        TipoSetor tipo,
        int capacidade,
        UUID filaId,
        String rotulo,
        UUID assentoId,
        String numero,
        EstadoAssento estado) {}

    List<Linha> linhas =
        jdbc.sql(
                """
                SELECT s.id AS setor_id, s.nome AS setor_nome, s.tipo, s.capacidade,
                       f.id AS fila_id, f.rotulo, a.id AS assento_id, a.numero, a.estado
                FROM setor s
                LEFT JOIN fila f ON f.setor_id = s.id
                LEFT JOIN assento a ON a.fila_id = f.id
                WHERE s.evento_id = :e
                ORDER BY s.ordem, f.ordem, a.id
                FOR UPDATE OF s
                """)
            .param("e", eventoId)
            .query(
                (r, n) ->
                    new Linha(
                        r.getObject("setor_id", UUID.class),
                        r.getString("setor_nome"),
                        TipoSetor.valueOf(r.getString("tipo")),
                        r.getInt("capacidade"),
                        r.getObject("fila_id", UUID.class),
                        r.getString("rotulo"),
                        r.getObject("assento_id", UUID.class),
                        r.getString("numero"),
                        r.getString("estado") == null
                            ? null
                            : EstadoAssento.valueOf(r.getString("estado"))))
            .list();
    // Seats are locked after the sectors by a second statement: Postgres cannot lock the
    // nullable side of an outer join.
    jdbc.sql(
            """
            SELECT a.id FROM assento a JOIN fila f ON f.id = a.fila_id
            JOIN setor s ON s.id = f.setor_id WHERE s.evento_id = :e FOR UPDATE OF a
            """)
        .param("e", eventoId)
        .query()
        .listOfRows();

    Map<UUID, MapaAtual.Setor> setores = new LinkedHashMap<>();
    Map<UUID, MapaAtual.Fila> filas = new HashMap<>();
    for (Linha l : linhas) {
      MapaAtual.Setor setor =
          setores.computeIfAbsent(
              l.setorId(),
              id ->
                  new MapaAtual.Setor(
                      id, l.setorNome(), l.tipo(), l.capacidade(), new ArrayList<>()));
      if (l.filaId() != null) {
        MapaAtual.Fila fila =
            filas.computeIfAbsent(
                l.filaId(),
                id -> {
                  MapaAtual.Fila nova = new MapaAtual.Fila(id, l.rotulo(), new ArrayList<>());
                  setor.filas().add(nova);
                  return nova;
                });
        if (l.assentoId() != null) {
          fila.assentos().add(new MapaAtual.Assento(l.assentoId(), l.numero(), l.estado()));
        }
      }
    }
    return new MapaAtual(new ArrayList<>(setores.values()));
  }

  @Override
  public void aplicar(UUID eventoId, MapaAtual atual, Mapa novo) {
    Map<String, MapaAtual.Setor> existentes = new HashMap<>();
    atual.setores().forEach(s -> existentes.put(s.nome(), s));

    Set<UUID> setoresRemovidos = new HashSet<>();
    Set<String> nomesNovos = new HashSet<>();
    novo.setores().forEach(s -> nomesNovos.add(s.nome()));

    for (MapaAtual.Setor s : atual.setores()) {
      if (!nomesNovos.contains(s.nome())) {
        setoresRemovidos.add(s.id());
      }
    }
    for (Mapa.SetorMapa s : novo.setores()) {
      MapaAtual.Setor antigo = existentes.get(s.nome());
      if (antigo != null && antigo.tipo() != s.tipo()) {
        setoresRemovidos.add(antigo.id()); // a sector that changes type is removed and added
        existentes.remove(s.nome());
      }
    }
    if (!setoresRemovidos.isEmpty()) {
      template.batchUpdate(
          "DELETE FROM setor WHERE id = ?",
          setoresRemovidos.stream().map(id -> new Object[] {id}).toList());
    }

    List<UUID> filasRemovidas = new ArrayList<>();
    List<UUID> assentosRemovidos = new ArrayList<>();
    int ordem = 0;
    List<Object[]> novasFilas = new ArrayList<>();
    List<Object[]> novosAssentos = new ArrayList<>();
    for (Mapa.SetorMapa s : novo.setores()) {
      MapaAtual.Setor antigo = existentes.get(s.nome());
      UUID setorId;
      if (antigo == null) {
        setorId = UUID.randomUUID();
        template.update(
            "INSERT INTO setor (id, evento_id, nome, tipo, capacidade, ordem)"
                + " VALUES (?, ?, ?, ?, ?, ?)",
            setorId,
            eventoId,
            s.nome(),
            s.tipo().name(),
            s.capacidade(),
            ordem);
      } else {
        setorId = antigo.id();
        template.update(
            "UPDATE setor SET capacidade = ?, ordem = ? WHERE id = ?",
            s.capacidade(),
            ordem,
            setorId);
      }
      ordem++;
      if (s.tipo() != TipoSetor.NUMERADO) {
        continue;
      }
      Map<String, MapaAtual.Fila> filasAntigas = new HashMap<>();
      if (antigo != null) {
        antigo.filas().forEach(f -> filasAntigas.put(f.rotulo(), f));
      }
      Set<String> rotulosNovos = new HashSet<>();
      int ordemFila = 0;
      for (Mapa.FilaMapa f : s.filas()) {
        rotulosNovos.add(f.rotulo());
        MapaAtual.Fila fila = filasAntigas.get(f.rotulo());
        UUID filaId;
        Set<String> numeros = new HashSet<>();
        if (fila == null) {
          filaId = UUID.randomUUID();
          novasFilas.add(new Object[] {filaId, setorId, f.rotulo(), ordemFila});
        } else {
          filaId = fila.id();
          template.update("UPDATE fila SET ordem = ? WHERE id = ?", ordemFila, filaId);
          for (MapaAtual.Assento a : fila.assentos()) {
            numeros.add(a.numero());
            if (!dentro(a.numero(), f.assentos())) {
              assentosRemovidos.add(a.id());
            }
          }
        }
        for (int n = 1; n <= f.assentos(); n++) {
          if (!numeros.contains(String.valueOf(n))) {
            novosAssentos.add(new Object[] {UUID.randomUUID(), filaId, String.valueOf(n)});
          }
        }
        ordemFila++;
      }
      filasAntigas.forEach(
          (rotulo, fila) -> {
            if (!rotulosNovos.contains(rotulo)) {
              filasRemovidas.add(fila.id());
            }
          });
    }
    if (!assentosRemovidos.isEmpty()) {
      template.batchUpdate(
          "DELETE FROM assento WHERE id = ?",
          assentosRemovidos.stream().map(id -> new Object[] {id}).toList());
    }
    if (!filasRemovidas.isEmpty()) {
      template.batchUpdate(
          "DELETE FROM fila WHERE id = ?",
          filasRemovidas.stream().map(id -> new Object[] {id}).toList());
    }
    if (!novasFilas.isEmpty()) {
      template.batchUpdate(
          "INSERT INTO fila (id, setor_id, rotulo, ordem) VALUES (?, ?, ?, ?)", novasFilas);
    }
    if (!novosAssentos.isEmpty()) {
      template.batchUpdate(
          "INSERT INTO assento (id, fila_id, numero) VALUES (?, ?, ?)", novosAssentos);
    }
  }

  private static boolean dentro(String numero, int assentos) {
    try {
      int n = Integer.parseInt(numero);
      return n >= 1 && n <= assentos;
    } catch (NumberFormatException e) {
      return false;
    }
  }

  @Override
  public List<SetorDoMapa> resumo(UUID eventoId) {
    Map<UUID, List<SetorDoMapa.FilaDoMapa>> filas = new HashMap<>();
    jdbc.sql(
            """
            SELECT f.setor_id, f.rotulo, count(a.id) AS assentos
            FROM fila f JOIN setor s ON s.id = f.setor_id LEFT JOIN assento a ON a.fila_id = f.id
            WHERE s.evento_id = :e GROUP BY f.id, f.setor_id, f.rotulo, f.ordem ORDER BY f.ordem
            """)
        .param("e", eventoId)
        .query(
            (r, n) -> {
              filas
                  .computeIfAbsent(r.getObject("setor_id", UUID.class), k -> new ArrayList<>())
                  .add(new SetorDoMapa.FilaDoMapa(r.getString("rotulo"), r.getInt("assentos")));
              return null;
            })
        .list();
    return jdbc.sql(
            "SELECT id, nome, tipo, capacidade FROM setor WHERE evento_id = :e ORDER BY ordem")
        .param("e", eventoId)
        .query(
            (r, n) ->
                new SetorDoMapa(
                    r.getObject("id", UUID.class),
                    r.getString("nome"),
                    TipoSetor.valueOf(r.getString("tipo")),
                    r.getInt("capacidade"),
                    filas.getOrDefault(r.getObject("id", UUID.class), List.of())))
        .list();
  }
}
