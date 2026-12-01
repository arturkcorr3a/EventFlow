package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.domain.DefinicaoSetor;
import java.util.List;

/** Body of {@code PUT .../mapa}: the whole map of the event. */
record MapaRequest(List<SetorRequest> setores) {

  /** One sector, as pista ({@code capacidade}), numbered by {@code grade} or by {@code filas}. */
  record SetorRequest(
      String nome, String tipo, Integer capacidade, GradeRequest grade, List<FilaRequest> filas) {

    DefinicaoSetor paraDominio() {
      return new DefinicaoSetor(
          nome,
          tipo,
          capacidade,
          grade == null ? null : new DefinicaoSetor.Grade(grade.filas(), grade.assentosPorFila()),
          filas == null
              ? null
              : filas.stream()
                  .map(f -> new DefinicaoSetor.DefinicaoFila(f.rotulo(), f.assentos()))
                  .toList());
    }
  }

  /** Rows by seats per row. */
  record GradeRequest(Integer filas, Integer assentosPorFila) {}

  /** One explicit row. */
  record FilaRequest(String rotulo, Integer assentos) {}

  List<DefinicaoSetor> paraDominio() {
    return setores == null ? null : setores.stream().map(SetorRequest::paraDominio).toList();
  }
}
