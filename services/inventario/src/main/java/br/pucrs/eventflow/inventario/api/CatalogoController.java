package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.EventoService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Public read of the published events. Search, filters and cache come with US-21. */
@RestController
@RequestMapping("/api/inventario/catalogo")
class CatalogoController {

  private final EventoService service;

  CatalogoController(EventoService service) {
    this.service = service;
  }

  @GetMapping("/eventos")
  PaginaResponse<EventoPublicoResponse> listar(
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
    OrganizadorEventoController.validarPagina(page, size);
    return PaginaResponse.de(service.listarPublicados(page, size), EventoPublicoResponse::de);
  }
}
