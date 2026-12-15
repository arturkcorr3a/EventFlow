package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.SetorDoMapa;
import java.util.List;
import java.util.UUID;

/** The map of an event: sectors with rows and seat counts. */
record MapaResponse(List<SetorResponse> setores) {

  /** A sector. */
  record SetorResponse(
      UUID id, String nome, String tipo, int capacidade, List<FilaResponse> filas) {}

  /** A row. */
  record FilaResponse(String rotulo, int assentos) {}

  static MapaResponse de(List<SetorDoMapa> setores) {
    return new MapaResponse(
        setores.stream()
            .map(
                s ->
                    new SetorResponse(
                        s.id(),
                        s.nome(),
                        s.tipo().name(),
                        s.capacidade(),
                        s.filas().stream()
                            .map(f -> new FilaResponse(f.rotulo(), f.assentos()))
                            .toList()))
            .toList());
  }
}
