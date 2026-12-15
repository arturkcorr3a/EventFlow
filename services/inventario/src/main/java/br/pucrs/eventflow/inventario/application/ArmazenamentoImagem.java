package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.TipoImagem;
import java.util.Optional;

/** Storage of event images. */
public interface ArmazenamentoImagem {

  /** Stores the content under a generated name and returns that name. */
  String salvar(byte[] conteudo, TipoImagem tipo);

  /** Deletes a stored image; does nothing if it does not exist. */
  void remover(String nome);

  /** Reads a stored image; empty if the name is not valid or does not exist. */
  Optional<byte[]> ler(String nome);
}
