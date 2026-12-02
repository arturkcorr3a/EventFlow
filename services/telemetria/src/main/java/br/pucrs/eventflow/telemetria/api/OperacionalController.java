package br.pucrs.eventflow.telemetria.api;

import br.pucrs.eventflow.telemetria.application.PainelOperacionalService;
import br.pucrs.eventflow.telemetria.domain.PainelOperacional;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operational platform health endpoints for {@code OPERADOR} and {@code ADMIN} (US-44). Both routes
 * serve the same snapshot while preserving the strict US-14 RBAC prefix matrix.
 */
@RestController
class OperacionalController {

  private final PainelOperacionalService painelService;

  OperacionalController(PainelOperacionalService painelService) {
    this.painelService = painelService;
  }

  @GetMapping("/api/telemetria/operador/painel")
  ResponseEntity<?> painelOperador(
      @RequestParam(name = "janelaMinutos", required = false) Integer janelaMinutos) {
    return consultar(janelaMinutos);
  }

  @GetMapping("/api/telemetria/admin/painel")
  ResponseEntity<?> painelAdmin(
      @RequestParam(name = "janelaMinutos", required = false) Integer janelaMinutos) {
    return consultar(janelaMinutos);
  }

  private ResponseEntity<?> consultar(Integer janelaMinutos) {
    try {
      PainelOperacional painel = painelService.consultar(janelaMinutos);
      return ResponseEntity.ok(painel);
    } catch (IllegalArgumentException ex) {
      return ResponseEntity.badRequest().body(Map.of("erro", ex.getMessage()));
    }
  }
}
