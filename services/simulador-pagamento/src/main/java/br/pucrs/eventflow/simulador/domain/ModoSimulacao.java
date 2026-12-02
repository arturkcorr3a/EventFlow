package br.pucrs.eventflow.simulador.domain;

/**
 * How the simulator picks the scenario: by test card ({@link #CARTAO}, the default) or forced to
 * the same scenario for every card (design D3).
 */
public enum ModoSimulacao {
  CARTAO(null),
  APROVADO(Cenario.APROVADO),
  RECUSADO(Cenario.RECUSADO_CARTAO),
  ATRASO(Cenario.ATRASO),
  ERRO(Cenario.ERRO);

  private final Cenario cenarioForcado;

  ModoSimulacao(Cenario cenarioForcado) {
    this.cenarioForcado = cenarioForcado;
  }

  /** Scenario of a charge with this card number under this mode. */
  public Cenario cenarioPara(String numeroCartao) {
    return cenarioForcado != null ? cenarioForcado : CartoesTeste.cenarioDo(numeroCartao);
  }
}
