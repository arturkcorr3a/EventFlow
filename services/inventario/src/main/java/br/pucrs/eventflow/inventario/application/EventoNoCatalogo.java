package br.pucrs.eventflow.inventario.application;

import java.time.Instant;
import java.util.UUID;

/** A published event as the public catalog shows it: no owner, no internal state. */
public record EventoNoCatalogo(
    UUID id,
    String nome,
    String descricao,
    String categoria,
    Instant dataHora,
    String local,
    String cidade,
    String imagemUrl,
    Instant aberturaVendasEm) {}
