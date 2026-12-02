package br.pucrs.eventflow.simulador.domain;

import java.util.Map;

/** Test card numbers and the scenario each one triggers; any other number approves. */
public final class CartoesTeste {

  public static final String APROVADO = "4111111111111111";
  public static final String RECUSADO = "4000000000000002";
  public static final String SALDO_INSUFICIENTE = "4000000000009995";
  public static final String ATRASO = "4000000000000036";
  public static final String ERRO = "4000000000000119";

  private static final Map<String, Cenario> CENARIOS =
      Map.of(
          APROVADO, Cenario.APROVADO,
          RECUSADO, Cenario.RECUSADO_CARTAO,
          SALDO_INSUFICIENTE, Cenario.RECUSADO_SALDO,
          ATRASO, Cenario.ATRASO,
          ERRO, Cenario.ERRO);

  private CartoesTeste() {}

  /** Scenario of a card number; unknown numbers approve, so any sample card works. */
  public static Cenario cenarioDo(String numeroCartao) {
    return CENARIOS.getOrDefault(numeroCartao, Cenario.APROVADO);
  }
}
