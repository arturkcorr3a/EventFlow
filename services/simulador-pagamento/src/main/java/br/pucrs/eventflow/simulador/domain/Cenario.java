package br.pucrs.eventflow.simulador.domain;

/**
 * Behavior simulated for one charge: the final state announced by the webhook and whether the
 * synchronous answer is delayed or fails (design D4).
 */
public enum Cenario {
  APROVADO(EstadoCobranca.APROVADO, null),
  RECUSADO_CARTAO(EstadoCobranca.RECUSADO, MotivoRecusa.CARTAO_RECUSADO),
  RECUSADO_SALDO(EstadoCobranca.RECUSADO, MotivoRecusa.SALDO_INSUFICIENTE),
  /** Answers only after the configured response delay, then approves. */
  ATRASO(EstadoCobranca.APROVADO, null),
  /** Answers 500: no charge is created and no webhook is sent. */
  ERRO(null, null);

  private final EstadoCobranca estadoFinal;
  private final MotivoRecusa motivo;

  Cenario(EstadoCobranca estadoFinal, MotivoRecusa motivo) {
    this.estadoFinal = estadoFinal;
    this.motivo = motivo;
  }

  /** State announced by the webhook; {@code null} for {@link #ERRO}, which creates no charge. */
  public EstadoCobranca estadoFinal() {
    return estadoFinal;
  }

  /** Decline reason, or {@code null} when the charge is approved. */
  public MotivoRecusa motivo() {
    return motivo;
  }

  /** Whether the synchronous answer is delayed. */
  public boolean atrasaResposta() {
    return this == ATRASO;
  }

  /** Whether the synchronous answer is a simulated failure. */
  public boolean falha() {
    return this == ERRO;
  }
}
