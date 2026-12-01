package br.pucrs.eventflow.inventario.domain;

/** A lot operation conflicts with the state of the sector, the other lots or the map. */
public class ConflitoDeLoteException extends RuntimeException {

  /** What the operation conflicts with. */
  public enum Codigo {
    CAPACIDADE_EXCEDIDA,
    PERIODO_SOBREPOSTO,
    LOTE_COM_VENDAS,
    SETOR_COM_LOTES,
    CAPACIDADE_ABAIXO_DOS_LOTES
  }

  private final Codigo codigo;

  /** Creates the exception for the given conflict. */
  public ConflitoDeLoteException(Codigo codigo) {
    super("Lot conflict: " + codigo);
    this.codigo = codigo;
  }

  /** The conflict. */
  public Codigo codigo() {
    return codigo;
  }
}
