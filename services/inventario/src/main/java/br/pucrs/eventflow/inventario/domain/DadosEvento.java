package br.pucrs.eventflow.inventario.domain;

import java.time.Instant;

/** Editable fields of an event. */
public record DadosEvento(
    String nome,
    String descricao,
    String categoria,
    Instant dataHora,
    String local,
    String cidade,
    Instant aberturaVendasEm) {}
