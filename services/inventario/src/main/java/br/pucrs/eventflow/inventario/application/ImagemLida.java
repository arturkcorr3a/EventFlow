package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.TipoImagem;

/** A stored image ready to be served. */
public record ImagemLida(byte[] conteudo, TipoImagem tipo) {}
