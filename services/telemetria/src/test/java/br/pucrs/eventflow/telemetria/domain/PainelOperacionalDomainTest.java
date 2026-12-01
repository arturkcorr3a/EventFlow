package br.pucrs.eventflow.telemetria.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class PainelOperacionalDomainTest {

  @Test
  void classificaEstadoServicoPorDisponibilidadeLatenciaEErros() {
    assertThat(EstadoServico.classificar(false, 10.0, 0.0)).isEqualTo(EstadoServico.INDISPONIVEL);
    assertThat(EstadoServico.classificar(true, 1200.0, 0.1)).isEqualTo(EstadoServico.CRITICO);
    assertThat(EstadoServico.classificar(true, 50.0, 5.5)).isEqualTo(EstadoServico.CRITICO);
    assertThat(EstadoServico.classificar(true, 260.0, 0.2)).isEqualTo(EstadoServico.ATENCAO);
    assertThat(EstadoServico.classificar(true, 80.0, 1.2)).isEqualTo(EstadoServico.ATENCAO);
    assertThat(EstadoServico.classificar(true, 95.0, 0.1)).isEqualTo(EstadoServico.SAUDAVEL);
    assertThat(EstadoServico.classificar(true, null, 0.0)).isEqualTo(EstadoServico.SAUDAVEL);
  }

  @Test
  void classificaTendenciaLagComTolerancia() {
    assertThat(TendenciaLag.classificar(100, 90)).isEqualTo(TendenciaLag.SUBINDO);
    assertThat(TendenciaLag.classificar(80, 95)).isEqualTo(TendenciaLag.CAINDO);
    assertThat(TendenciaLag.classificar(42, 40)).isEqualTo(TendenciaLag.ESTAVEL);
    assertThat(TendenciaLag.classificar(40, 45)).isEqualTo(TendenciaLag.ESTAVEL);
  }

  @Test
  void normalizaValoresNegativosENaoFinitos() {
    LagConsumidor lag = new LagConsumidor("order.paid", "emissao", -10, TendenciaLag.ESTAVEL);
    assertThat(lag.lag()).isZero();

    Instant now = Instant.parse("2026-12-01T14:00:00Z");
    assertThat(new PontoSerieOperacional(now, Double.NaN).valor()).isZero();
    assertThat(new PontoSerieOperacional(now, -5.0).valor()).isZero();
    assertThat(new PontoSerieOperacional(now, 12.5).valor()).isEqualTo(12.5);
  }

  @Test
  void painelIndisponivelListaOsCincoServicosComoIndisponiveis() {
    Instant now = Instant.parse("2026-12-01T14:00:00Z");
    PainelOperacional painel = PainelOperacional.indisponivel(now, 15);

    assertThat(painel.fonteDisponivel()).isFalse();
    assertThat(painel.janelaMinutos()).isEqualTo(15);
    assertThat(painel.servicos())
        .extracting(SaudeServico::codigo)
        .containsExactly("iam", "inventario", "checkout", "emissao", "telemetria");
    assertThat(painel.servicos())
        .allSatisfy(s -> assertThat(s.estado()).isEqualTo(EstadoServico.INDISPONIVEL));
  }
}
