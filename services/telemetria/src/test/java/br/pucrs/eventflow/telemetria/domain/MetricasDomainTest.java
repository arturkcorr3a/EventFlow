package br.pucrs.eventflow.telemetria.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MetricasDomainTest {

  private static final UUID EVENTO_ID = UUID.randomUUID();
  private static final UUID SETOR_ID = UUID.randomUUID();

  @Test
  void truncatesInstantToStartOfMinute() {
    JanelaMetrica janela = JanelaMetrica.de(Instant.parse("2026-12-01T15:04:59.987Z"));
    assertThat(janela.inicio()).isEqualTo(Instant.parse("2026-12-01T15:04:00Z"));
    assertThatThrownBy(() -> JanelaMetrica.de(null))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }

  @Test
  void createsValidIncrementsAndRejectsNegativeValues() {
    assertThat(IncrementoMetrica.visita().visitas()).isEqualTo(1);
    assertThat(IncrementoMetrica.reservaCriada().reservasCriadas()).isEqualTo(1);
    assertThat(IncrementoMetrica.reservaExpirada().reservasExpiradas()).isEqualTo(1);
    assertThat(IncrementoMetrica.reservaCancelada().reservasCanceladas()).isEqualTo(1);
    assertThat(IncrementoMetrica.pedidoPago(BigDecimal.valueOf(150)).pedidosPagos()).isEqualTo(1);
    assertThat(IncrementoMetrica.ingressosEmitidos(3).ingressosVendidos()).isEqualTo(3);

    assertThatThrownBy(() -> new IncrementoMetrica(-1, 0, BigDecimal.ZERO, 0, 0, 0, 0))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> IncrementoMetrica.pedidoPago(BigDecimal.valueOf(-1)))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }

  @Test
  void computesConversionAndSectorOccupancySafely() {
    Instant m1 = Instant.parse("2026-12-01T15:01:00Z");
    Instant m2 = Instant.parse("2026-12-01T15:02:00Z");
    MetricaJanela w1 = new MetricaJanela(EVENTO_ID, m1, 3, 2, new BigDecimal("200.00"), 2, 1, 0, 1);
    MetricaJanela w2 = new MetricaJanela(EVENTO_ID, m2, 1, 0, BigDecimal.ZERO, 1, 0, 1, 0);
    OcupacaoSetor pista = new OcupacaoSetor(SETOR_ID, "Pista", 100, 2);
    OcupacaoSetor semCapacidade = new OcupacaoSetor(UUID.randomUUID(), "VIP", 0, 0);

    assertThat(w1.taxaConversao()).isEqualByComparingTo("0.3333");
    assertThat(new MetricaJanela(EVENTO_ID, m1, 0, 0, null, 0, 0, 0, 0).taxaConversao())
        .isEqualByComparingTo("0.0000");
    assertThat(pista.taxaOcupacao()).isEqualByComparingTo("0.0200");
    assertThat(semCapacidade.taxaOcupacao()).isEqualByComparingTo("0.0000");

    MetricasAcumuladas acumulado =
        MetricasAcumuladas.de(EVENTO_ID, List.of(w1, w2), List.of(pista));
    assertThat(acumulado.visitas()).isEqualTo(4);
    assertThat(acumulado.pedidosPagos()).isEqualTo(1);
    assertThat(acumulado.ingressosVendidos()).isEqualTo(2);
    assertThat(acumulado.receita()).isEqualByComparingTo("200.00");
    assertThat(acumulado.reservasCriadas()).isEqualTo(3);
    assertThat(acumulado.reservasExpiradas()).isEqualTo(1);
    assertThat(acumulado.reservasCanceladas()).isEqualTo(1);
    assertThat(acumulado.taxaConversao()).isEqualByComparingTo("0.2500");
    assertThat(acumulado.ocupacaoSetores()).containsExactly(pista);

    AtualizacaoMetrica update = new AtualizacaoMetrica(EVENTO_ID, m1, w1, acumulado);
    assertThat(update.eventoId()).isEqualTo(EVENTO_ID);
  }
}
