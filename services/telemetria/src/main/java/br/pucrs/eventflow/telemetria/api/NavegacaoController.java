package br.pucrs.eventflow.telemetria.api;

import br.pucrs.eventflow.telemetria.application.ColetaNavegacaoService;
import br.pucrs.eventflow.telemetria.domain.ItemNavegacao;
import br.pucrs.eventflow.telemetria.domain.LoteNavegacao;
import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import br.pucrs.eventflow.telemetria.domain.TipoNavegacao;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lightweight public endpoint for asynchronous navigation event collection (US-41.1). */
@RestController
@RequestMapping("/api/telemetria/navegacao")
class NavegacaoController {

  private final ColetaNavegacaoService coleta;

  NavegacaoController(ColetaNavegacaoService coleta) {
    this.coleta = coleta;
  }

  @PostMapping
  ResponseEntity<Void> coletar(
      @RequestBody LoteNavegacaoRequest body, @AuthenticationPrincipal Jwt jwt) {
    if (body == null || body.eventos() == null) {
      throw new TelemetriaInvalidaException("eventos is required");
    }
    Instant agora = coleta.agora();
    List<ItemNavegacao> itens =
        body.eventos().stream()
            .map(
                item -> {
                  if (item == null) {
                    throw new TelemetriaInvalidaException("eventos must not contain null items");
                  }
                  Instant ocorridoEm = item.ocorridoEm() != null ? item.ocorridoEm() : agora;
                  return new ItemNavegacao(
                      item.eventoId(), item.tipo(), item.setorId(), ocorridoEm);
                })
            .toList();
    LoteNavegacao lote = new LoteNavegacao(body.sessaoId(), clienteIdOf(jwt), itens);
    coleta.coletar(lote);
    return ResponseEntity.accepted().build();
  }

  private static UUID clienteIdOf(Jwt jwt) {
    if (jwt == null || jwt.getSubject() == null || jwt.getSubject().isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(jwt.getSubject());
    } catch (IllegalArgumentException ignored) {
      return null;
    }
  }

  record LoteNavegacaoRequest(String sessaoId, List<ItemNavegacaoRequest> eventos) {}

  record ItemNavegacaoRequest(
      UUID eventoId, TipoNavegacao tipo, UUID setorId, Instant ocorridoEm) {}
}
