package br.pucrs.eventflow.inventario.application;

/** The uploaded image was refused. */
public class ImagemRejeitadaException extends RuntimeException {

  /** Why the image was refused. */
  public enum Motivo {
    TIPO_NAO_SUPORTADO,
    TAMANHO_EXCEDIDO
  }

  private final Motivo motivo;

  /** Creates the exception for the given reason. */
  public ImagemRejeitadaException(Motivo motivo) {
    super("Image rejected: " + motivo);
    this.motivo = motivo;
  }

  /** The reason. */
  public Motivo motivo() {
    return motivo;
  }
}
