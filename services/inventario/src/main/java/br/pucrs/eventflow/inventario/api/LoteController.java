package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.LoteService;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Lots of an event, for its organizer. */
@RestController
@RequestMapping("/api/inventario/organizador/eventos/{eventoId}/lotes")
class LoteController {

  private final LoteService service;

  LoteController(LoteService service) {
    this.service = service;
  }

  @PostMapping
  ResponseEntity<LoteResponse> criar(
      @AuthenticationPrincipal Jwt token,
      @PathVariable UUID eventoId,
      @RequestBody LoteRequest body) {
    LoteResponse criado = LoteResponse.de(service.criar(dono(token), eventoId, body.paraDominio()));
    return ResponseEntity.created(
            URI.create("/api/inventario/organizador/eventos/" + eventoId + "/lotes/" + criado.id()))
        .body(criado);
  }

  @GetMapping
  Map<String, List<LoteResponse>> listar(
      @AuthenticationPrincipal Jwt token, @PathVariable UUID eventoId) {
    return Map.of(
        "lotes", service.listar(dono(token), eventoId).stream().map(LoteResponse::de).toList());
  }

  @PutMapping("/{loteId}")
  LoteResponse alterar(
      @AuthenticationPrincipal Jwt token,
      @PathVariable UUID eventoId,
      @PathVariable UUID loteId,
      @RequestBody LoteRequest body) {
    return LoteResponse.de(service.alterar(dono(token), eventoId, loteId, body.paraDominio()));
  }

  @DeleteMapping("/{loteId}")
  ResponseEntity<Void> remover(
      @AuthenticationPrincipal Jwt token, @PathVariable UUID eventoId, @PathVariable UUID loteId) {
    service.remover(dono(token), eventoId, loteId);
    return ResponseEntity.noContent().build();
  }

  private static UUID dono(Jwt token) {
    try {
      return UUID.fromString(token.getSubject());
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
  }
}
