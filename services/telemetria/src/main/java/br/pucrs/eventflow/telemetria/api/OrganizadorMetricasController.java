package br.pucrs.eventflow.telemetria.api;

import br.pucrs.eventflow.telemetria.application.PainelOrganizadorService;
import br.pucrs.eventflow.telemetria.domain.EventoResumo;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.MetricasAcumuladas;
import br.pucrs.eventflow.telemetria.domain.OcupacaoSetor;
import br.pucrs.eventflow.telemetria.domain.PainelOrganizador;
import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Organizer sales dashboard REST API (US-43.1). Guarded by {@code ROLE_ORGANIZADOR}. */
@RestController
@RequestMapping("/api/telemetria/organizador/eventos")
class OrganizadorMetricasController {

  private final PainelOrganizadorService painelService;

  OrganizadorMetricasController(PainelOrganizadorService painelService) {
    this.painelService = painelService;
  }

  @GetMapping
  List<EventoResumo> listarEventos(@AuthenticationPrincipal Jwt jwt) {
    return painelService.listarEventos(subjectOf(jwt));
  }

  @GetMapping("/{eventoId}/metricas")
  ResponseEntity<PainelOrganizadorResponse> consultarMetricas(
      @PathVariable UUID eventoId,
      @RequestParam(required = false) String de,
      @RequestParam(required = false) String ate,
      @AuthenticationPrincipal Jwt jwt) {
    Instant inicio = parseOptionalInstant(de, "de");
    Instant fim = parseOptionalInstant(ate, "ate");
    return painelService
        .consultarPainel(eventoId, subjectOf(jwt), inicio, fim)
        .map(OrganizadorMetricasController::toResponse)
        .map(ResponseEntity::ok)
        .orElseGet(() -> ResponseEntity.notFound().build());
  }

  private static UUID subjectOf(Jwt jwt) {
    try {
      return UUID.fromString(jwt.getSubject());
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new TelemetriaInvalidaException("Invalid JWT subject");
    }
  }

  private static Instant parseOptionalInstant(String raw, String field) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return Instant.parse(raw);
    } catch (DateTimeParseException e) {
      throw new TelemetriaInvalidaException("Invalid ISO-8601 timestamp for " + field);
    }
  }

  private static PainelOrganizadorResponse toResponse(PainelOrganizador painel) {
    MetricasAcumuladas a = painel.acumulado();
    return new PainelOrganizadorResponse(
        painel.eventoId(),
        painel.eventoNome(),
        new AcumuladoResponse(
            a.visitas(),
            a.ingressosVendidos(),
            a.receita(),
            a.reservasCriadas(),
            a.reservasExpiradas(),
            a.reservasCanceladas(),
            a.pedidosPagos(),
            a.taxaConversao(),
            a.ocupacaoSetores().stream().map(OrganizadorMetricasController::toSetor).toList()),
        painel.janelas().stream().map(OrganizadorMetricasController::toJanela).toList());
  }

  private static SetorResponse toSetor(OcupacaoSetor setor) {
    return new SetorResponse(
        setor.setorId(),
        setor.nome(),
        setor.capacidade(),
        setor.lugaresVendidos(),
        setor.taxaOcupacao());
  }

  private static JanelaResponse toJanela(MetricaJanela j) {
    return new JanelaResponse(
        j.janelaInicio(),
        j.visitas(),
        j.ingressosVendidos(),
        j.receita(),
        j.reservasCriadas(),
        j.reservasExpiradas(),
        j.reservasCanceladas(),
        j.pedidosPagos(),
        j.taxaConversao());
  }

  record PainelOrganizadorResponse(
      UUID eventoId,
      String eventoNome,
      AcumuladoResponse acumulado,
      List<JanelaResponse> janelas) {}

  record AcumuladoResponse(
      int visitas,
      int ingressosVendidos,
      BigDecimal receita,
      int reservasCriadas,
      int reservasExpiradas,
      int reservasCanceladas,
      int pedidosPagos,
      BigDecimal taxaConversao,
      List<SetorResponse> ocupacaoSetores) {}

  record SetorResponse(
      UUID setorId, String nome, int capacidade, int lugaresVendidos, BigDecimal taxaOcupacao) {}

  record JanelaResponse(
      Instant janelaInicio,
      int visitas,
      int ingressosVendidos,
      BigDecimal receita,
      int reservasCriadas,
      int reservasExpiradas,
      int reservasCanceladas,
      int pedidosPagos,
      BigDecimal taxaConversao) {}
}
