package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.domain.DadosEvento;
import java.time.Instant;

/** Body of the create and update calls; validation belongs to the domain. */
record EventoRequest(
    String nome,
    String descricao,
    String categoria,
    Instant dataHora,
    String local,
    String cidade,
    Instant aberturaVendasEm) {

  DadosEvento paraDominio() {
    return new DadosEvento(nome, descricao, categoria, dataHora, local, cidade, aberturaVendasEm);
  }
}
