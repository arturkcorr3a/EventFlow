package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.CatalogoService;
import br.pucrs.eventflow.inventario.application.DetalheEvento;
import br.pucrs.eventflow.inventario.application.FiltroCatalogo;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public read of the published events: list with search and filters, and the event page. */
@RestController
@RequestMapping("/api/inventario/catalogo")
class CatalogoController {

  private final CatalogoService service;

  CatalogoController(CatalogoService service) {
    this.service = service;
  }

  @GetMapping("/eventos")
  PaginaResponse<EventoPublicoResponse> listar(
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String cidade,
      @RequestParam(required = false) String categoria,
      @RequestParam(required = false) Instant de,
      @RequestParam(required = false) Instant ate,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    OrganizadorEventoController.validarPagina(page, size);
    return PaginaResponse.de(
        service.listar(new FiltroCatalogo(q, cidade, categoria, de, ate), page, size),
        EventoPublicoResponse::de);
  }

  @GetMapping("/eventos/{id}")
  ResponseEntity<DetalheEvento> detalhe(@PathVariable UUID id) {
    return service
        .detalhe(id)
        .map(ResponseEntity::ok)
        .orElseGet(() -> ResponseEntity.notFound().build());
  }
}
