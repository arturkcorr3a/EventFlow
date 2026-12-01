package br.pucrs.eventflow.inventario.domain;

/** Where a lot is in its sale: on sale, waiting for its turn, sold out or past its period. */
public enum SituacaoLote {
  VIGENTE,
  AGUARDANDO,
  ESGOTADO,
  ENCERRADO
}
