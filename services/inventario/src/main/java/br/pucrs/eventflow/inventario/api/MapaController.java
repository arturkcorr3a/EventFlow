package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.MapaService;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Seat map of an event, for its organizer. */
@RestController
@RequestMapping("/api/inventario/organizador/eventos/{id}/mapa")
class MapaController {

  private final MapaService service;

  MapaController(MapaService service) {
    this.service = service;
  }

  @PutMapping
  MapaResponse definir(
      @AuthenticationPrincipal Jwt token, @PathVariable UUID id, @RequestBody MapaRequest body) {
    return MapaResponse.de(service.definir(dono(token), id, body.paraDominio()));
  }

  @GetMapping
  MapaResponse consultar(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
    return MapaResponse.de(service.consultar(dono(token), id));
  }

  private static UUID dono(Jwt token) {
    try {
      return UUID.fromString(token.getSubject());
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
  }
}
