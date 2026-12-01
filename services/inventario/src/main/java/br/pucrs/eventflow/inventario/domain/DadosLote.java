package br.pucrs.eventflow.inventario.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Fields of a lot as the organizer sends them; unchecked, {@link RegrasDeLote} validates. */
public record DadosLote(
    UUID setorId,
    String nome,
    BigDecimal preco,
    Integer quantidade,
    Instant inicioVenda,
    Instant fimVenda) {}
