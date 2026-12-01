package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.EventoService;
import java.io.IOException;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** Event management by the organizer; the owner is always the {@code sub} of the token. */
@RestController
@RequestMapping("/api/inventario/organizador/eventos")
class OrganizadorEventoController {

  private static final int MAX_PAGE_SIZE = 100;

  private final EventoService service;

  OrganizadorEventoController(EventoService service) {
    this.service = service;
  }

  @PostMapping
  ResponseEntity<EventoResponse> criar(
      @AuthenticationPrincipal Jwt token, @RequestBody EventoRequest body) {
    EventoResponse criado = EventoResponse.de(service.criar(dono(token), body.paraDominio()));
    return ResponseEntity.created(URI.create("/api/inventario/organizador/eventos/" + criado.id()))
        .body(criado);
  }

  @GetMapping
  PaginaResponse<EventoResponse> listar(
      @AuthenticationPrincipal Jwt token,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    validarPagina(page, size);
    return PaginaResponse.de(service.listar(dono(token), page, size), EventoResponse::de);
  }

  @GetMapping("/{id}")
  EventoResponse consultar(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
    return EventoResponse.de(service.consultar(dono(token), id));
  }

  @PutMapping("/{id}")
  EventoResponse alterar(
      @AuthenticationPrincipal Jwt token, @PathVariable UUID id, @RequestBody EventoRequest body) {
    return EventoResponse.de(service.alterar(dono(token), id, body.paraDominio()));
  }

  @PostMapping("/{id}/publicar")
  EventoResponse publicar(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
    return EventoResponse.de(service.publicar(dono(token), id));
  }

  @PostMapping("/{id}/encerrar")
  EventoResponse encerrar(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
    return EventoResponse.de(service.encerrar(dono(token), id));
  }

  @PostMapping("/{id}/cancelar")
  EventoResponse cancelar(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
    return EventoResponse.de(service.cancelar(dono(token), id));
  }

  @PutMapping(value = "/{id}/imagem", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
  EventoResponse enviarImagem(
      @AuthenticationPrincipal Jwt token,
      @PathVariable UUID id,
      @RequestPart("arquivo") MultipartFile arquivo)
      throws IOException {
    return EventoResponse.de(service.enviarImagem(dono(token), id, arquivo.getBytes()));
  }

  static void validarPagina(int page, int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new IllegalArgumentException("invalid page parameters");
    }
  }

  private static UUID dono(Jwt token) {
    try {
      return UUID.fromString(token.getSubject());
    } catch (IllegalArgumentException | NullPointerException e) {
      throw new org.springframework.web.server.ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }
  }
}
