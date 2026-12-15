package br.pucrs.eventflow.inventario.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The seat map of an event as it should be: validated sectors with their rows. Seats are not
 * materialised: row {@code R} with {@code n} seats has the seats numbered "1" to "n".
 */
public final class Mapa {

  /** Largest general admission capacity. */
  public static final int MAX_PISTA = 100_000;

  /** Largest number of rows in a numbered sector. */
  public static final int MAX_FILAS = 200;

  /** Largest number of seats in a row. */
  public static final int MAX_ASSENTOS_POR_FILA = 500;

  /** Largest number of numbered seats in an event. */
  public static final int MAX_ASSENTOS = 50_000;

  static final int MAX_NOME = 100;
  static final int MAX_ROTULO = 20;

  /** A validated sector. */
  public record SetorMapa(String nome, TipoSetor tipo, int capacidade, List<FilaMapa> filas) {}

  /** A validated row: its seats are numbered "1" to {@code assentos}. */
  public record FilaMapa(String rotulo, int assentos) {}

  private final List<SetorMapa> setores;

  private Mapa(List<SetorMapa> setores) {
    this.setores = setores;
  }

  /** The sectors, in the order the organizer defined them. */
  public List<SetorMapa> setores() {
    return setores;
  }

  /** Validates the description and expands it; throws with every problem found. */
  public static Mapa de(List<DefinicaoSetor> definicoes) {
    List<String> problemas = new ArrayList<>();
    if (definicoes == null || definicoes.isEmpty()) {
      throw new MapaInvalidoException(List.of("O mapa precisa de ao menos um setor."));
    }
    List<SetorMapa> setores = new ArrayList<>();
    Set<String> nomes = new HashSet<>();
    long totalAssentos = 0;
    for (int i = 0; i < definicoes.size(); i++) {
      String rotulo = "Setor " + (i + 1);
      DefinicaoSetor d = definicoes.get(i);
      SetorMapa setor = setor(d, rotulo, nomes, problemas);
      if (setor != null) {
        setores.add(setor);
        if (setor.tipo() == TipoSetor.NUMERADO) {
          totalAssentos += setor.capacidade();
        }
      }
    }
    if (totalAssentos > MAX_ASSENTOS) {
      problemas.add("O mapa passa do limite de " + MAX_ASSENTOS + " assentos numerados.");
    }
    if (!problemas.isEmpty()) {
      throw new MapaInvalidoException(problemas);
    }
    return new Mapa(List.copyOf(setores));
  }

  private static SetorMapa setor(
      DefinicaoSetor d, String rotulo, Set<String> nomes, List<String> problemas) {
    int antes = problemas.size();
    String nome = d.nome() == null ? "" : d.nome().trim();
    if (nome.isEmpty() || nome.length() > MAX_NOME) {
      problemas.add(rotulo + ": o nome é obrigatório e tem até " + MAX_NOME + " caracteres.");
    } else if (!nomes.add(nome.toLowerCase(Locale.ROOT))) {
      problemas.add(rotulo + ": o nome \"" + nome + "\" já foi usado em outro setor.");
    }
    TipoSetor tipo = tipo(d.tipo());
    if (tipo == null) {
      problemas.add(rotulo + ": o tipo deve ser PISTA ou NUMERADO.");
      return null;
    }
    SetorMapa setor =
        tipo == TipoSetor.PISTA
            ? pista(d, nome, rotulo, problemas)
            : numerado(d, nome, rotulo, problemas);
    return problemas.size() == antes ? setor : null;
  }

  private static TipoSetor tipo(String texto) {
    if (texto == null) {
      return null;
    }
    try {
      return TipoSetor.valueOf(texto);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }

  private static SetorMapa pista(
      DefinicaoSetor d, String nome, String rotulo, List<String> problemas) {
    if (d.capacidade() == null || d.capacidade() < 1 || d.capacidade() > MAX_PISTA) {
      problemas.add(rotulo + ": a capacidade deve estar entre 1 e " + MAX_PISTA + ".");
      return null;
    }
    return new SetorMapa(nome, TipoSetor.PISTA, d.capacidade(), List.of());
  }

  private static SetorMapa numerado(
      DefinicaoSetor d, String nome, String rotulo, List<String> problemas) {
    boolean grade = d.grade() != null;
    boolean filas = d.filas() != null && !d.filas().isEmpty();
    if (grade == filas) {
      problemas.add(rotulo + ": informe a grade ou a lista de filas (apenas uma das duas).");
      return null;
    }
    List<FilaMapa> resultado = new ArrayList<>();
    if (grade) {
      Integer totalFilas = d.grade().filas();
      Integer porFila = d.grade().assentosPorFila();
      if (totalFilas == null || totalFilas < 1 || totalFilas > MAX_FILAS) {
        problemas.add(rotulo + ": a grade deve ter de 1 a " + MAX_FILAS + " filas.");
      }
      if (porFila == null || porFila < 1 || porFila > MAX_ASSENTOS_POR_FILA) {
        problemas.add(
            rotulo + ": a grade deve ter de 1 a " + MAX_ASSENTOS_POR_FILA + " assentos por fila.");
      }
      if (totalFilas != null
          && porFila != null
          && totalFilas >= 1
          && totalFilas <= MAX_FILAS
          && porFila >= 1
          && porFila <= MAX_ASSENTOS_POR_FILA) {
        for (int i = 0; i < totalFilas; i++) {
          resultado.add(new FilaMapa(rotuloPlanilha(i), porFila));
        }
      }
    } else {
      resultado.addAll(filasExplicitas(d.filas(), rotulo, problemas));
    }
    if (resultado.isEmpty()) {
      return null;
    }
    int capacidade = resultado.stream().mapToInt(FilaMapa::assentos).sum();
    return new SetorMapa(nome, TipoSetor.NUMERADO, capacidade, List.copyOf(resultado));
  }

  private static List<FilaMapa> filasExplicitas(
      List<DefinicaoSetor.DefinicaoFila> filas, String rotulo, List<String> problemas) {
    List<FilaMapa> resultado = new ArrayList<>();
    Set<String> rotulos = new HashSet<>();
    if (filas.size() > MAX_FILAS) {
      problemas.add(rotulo + ": o setor pode ter no máximo " + MAX_FILAS + " filas.");
      return List.of();
    }
    for (int i = 0; i < filas.size(); i++) {
      DefinicaoSetor.DefinicaoFila f = filas.get(i);
      String nome = f.rotulo() == null ? "" : f.rotulo().trim();
      String onde = rotulo + ", fila " + (i + 1);
      boolean ok = true;
      if (nome.isEmpty() || nome.length() > MAX_ROTULO) {
        problemas.add(onde + ": o rótulo é obrigatório e tem até " + MAX_ROTULO + " caracteres.");
        ok = false;
      } else if (!rotulos.add(nome)) {
        problemas.add(onde + ": o rótulo \"" + nome + "\" está repetido.");
        ok = false;
      }
      if (f.assentos() == null || f.assentos() < 1 || f.assentos() > MAX_ASSENTOS_POR_FILA) {
        problemas.add(onde + ": a fila deve ter de 1 a " + MAX_ASSENTOS_POR_FILA + " assentos.");
        ok = false;
      }
      if (ok) {
        resultado.add(new FilaMapa(nome, f.assentos()));
      }
    }
    return resultado;
  }

  /** Spreadsheet-style row label: A to Z, then AA, AB, and so on (zero-based index). */
  public static String rotuloPlanilha(int indice) {
    StringBuilder rotulo = new StringBuilder();
    int n = indice;
    do {
      rotulo.insert(0, (char) ('A' + n % 26));
      n = n / 26 - 1;
    } while (n >= 0);
    return rotulo.toString();
  }

  /**
   * Labels ({@code Setor/Fila-numero}) of the seats that are reserved or sold in the stored map and
   * would not exist in this one. A seat is the same if sector name, row label and number match.
   */
  public List<String> assentosEmUsoQueSairiam(MapaAtual atual) {
    Map<String, Map<String, Integer>> novos = new HashMap<>();
    for (SetorMapa s : setores) {
      if (s.tipo() == TipoSetor.NUMERADO) {
        Map<String, Integer> filas = new HashMap<>();
        s.filas().forEach(f -> filas.put(f.rotulo(), f.assentos()));
        novos.put(s.nome(), filas);
      }
    }
    List<String> saem = new ArrayList<>();
    for (MapaAtual.Setor s : atual.setores()) {
      Map<String, Integer> filas = s.tipo() == TipoSetor.NUMERADO ? novos.get(s.nome()) : null;
      for (MapaAtual.Fila f : s.filas()) {
        Integer assentos = filas == null ? null : filas.get(f.rotulo());
        for (MapaAtual.Assento a : f.assentos()) {
          if (a.estado() != EstadoAssento.LIVRE && !existe(assentos, a.numero())) {
            saem.add(s.nome() + "/" + f.rotulo() + "-" + a.numero());
          }
        }
      }
    }
    return saem;
  }

  private static boolean existe(Integer assentos, String numero) {
    if (assentos == null) {
      return false;
    }
    try {
      int n = Integer.parseInt(numero);
      return n >= 1 && n <= assentos;
    } catch (NumberFormatException e) {
      return false;
    }
  }
}
