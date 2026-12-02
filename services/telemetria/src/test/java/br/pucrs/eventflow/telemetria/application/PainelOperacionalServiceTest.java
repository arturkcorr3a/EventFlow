package br.pucrs.eventflow.telemetria.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.telemetria.domain.PainelOperacional;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PainelOperacionalServiceTest {

  @Test
  void usaJanelaPadraoDe15MinutosQuandoOmitida() {
    AtomicInteger received = new AtomicInteger();
    PainelOperacionalService service =
        new PainelOperacionalService(
            janela -> {
              received.set(janela);
              return PainelOperacional.indisponivel(Instant.now(), janela);
            });

    PainelOperacional result = service.consultar(null);

    assertThat(received.get()).isEqualTo(15);
    assertThat(result.janelaMinutos()).isEqualTo(15);
  }

  @Test
  void rejeitaJanelaForaDasPermitidas() {
    PainelOperacionalService service =
        new PainelOperacionalService(
            janela -> PainelOperacional.indisponivel(Instant.now(), janela));

    assertThatThrownBy(() -> service.consultar(10))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("15, 30 ou 60");
  }
}
