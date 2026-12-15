package br.pucrs.eventflow.telemetria.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.telemetria.application.PainelOperacionalService;
import br.pucrs.eventflow.telemetria.domain.PainelOperacional;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class OperacionalControllerTest {

  @Test
  void returnsDashboardForOperadorAndAdmin() {
    PainelOperacionalService service = mock(PainelOperacionalService.class);
    PainelOperacional snapshot =
        PainelOperacional.indisponivel(Instant.parse("2026-12-01T14:00:00Z"), 15);
    when(service.consultar(15)).thenReturn(snapshot);
    OperacionalController controller = new OperacionalController(service);

    ResponseEntity<?> opResp = controller.painelOperador(15);
    ResponseEntity<?> adminResp = controller.painelAdmin(15);

    assertThat(opResp.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(opResp.getBody()).isEqualTo(snapshot);
    assertThat(adminResp.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(adminResp.getBody()).isEqualTo(snapshot);
  }

  @Test
  void retornaBadRequestParaJanelaInvalida() {
    PainelOperacionalService service = mock(PainelOperacionalService.class);
    when(service.consultar(99)).thenThrow(new IllegalArgumentException("janela invalida"));
    OperacionalController controller = new OperacionalController(service);

    ResponseEntity<?> resp = controller.painelOperador(99);

    assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
  }
}
