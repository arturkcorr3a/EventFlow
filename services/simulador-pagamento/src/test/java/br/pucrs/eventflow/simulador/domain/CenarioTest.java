package br.pucrs.eventflow.simulador.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Scenarios "Resultado por cartão de teste" and the forced modes of the simulador spec. */
class CenarioTest {

  @ParameterizedTest
  @CsvSource({
    "4111111111111111, APROVADO",
    "4000000000000002, RECUSADO_CARTAO",
    "4000000000009995, RECUSADO_SALDO",
    "4000000000000036, ATRASO",
    "4000000000000119, ERRO",
    "5555555555554444, APROVADO"
  })
  void testCardsPickTheirScenario(String card, Cenario expected) {
    assertThat(CartoesTeste.cenarioDo(card)).isEqualTo(expected);
    assertThat(ModoSimulacao.CARTAO.cenarioPara(card)).isEqualTo(expected);
  }

  @ParameterizedTest
  @CsvSource({"APROVADO, APROVADO", "RECUSADO, RECUSADO_CARTAO", "ATRASO, ATRASO", "ERRO, ERRO"})
  void forcedModeIgnoresTheCard(ModoSimulacao mode, Cenario expected) {
    assertThat(mode.cenarioPara(CartoesTeste.APROVADO)).isEqualTo(expected);
    assertThat(mode.cenarioPara(CartoesTeste.ERRO)).isEqualTo(expected);
  }

  @Test
  void scenarioCarriesFinalStateAndReason() {
    assertThat(Cenario.APROVADO.estadoFinal()).isEqualTo(EstadoCobranca.APROVADO);
    assertThat(Cenario.APROVADO.motivo()).isNull();
    assertThat(Cenario.RECUSADO_CARTAO.estadoFinal()).isEqualTo(EstadoCobranca.RECUSADO);
    assertThat(Cenario.RECUSADO_CARTAO.motivo()).isEqualTo(MotivoRecusa.CARTAO_RECUSADO);
    assertThat(Cenario.RECUSADO_SALDO.motivo()).isEqualTo(MotivoRecusa.SALDO_INSUFICIENTE);
    assertThat(Cenario.ATRASO.estadoFinal()).isEqualTo(EstadoCobranca.APROVADO);
    assertThat(Cenario.ATRASO.atrasaResposta()).isTrue();
    assertThat(Cenario.APROVADO.atrasaResposta()).isFalse();
    assertThat(Cenario.ERRO.falha()).isTrue();
    assertThat(Cenario.ERRO.estadoFinal()).isNull();
  }
}
