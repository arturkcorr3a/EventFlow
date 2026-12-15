package br.pucrs.eventflow.inventario.application;

import java.util.List;

/** The page of an event: its data and its sectors with prices and availability. */
public record DetalheEvento(EventoNoCatalogo evento, List<SetorNoCatalogo> setores) {}
