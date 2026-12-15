package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.OrganizadorService;
import br.pucrs.eventflow.iam.domain.EstadoOrganizador;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Admin's review of the accreditation requests (US-15). The role ADMIN is required by the
 * security configuration for every route under {@code /api/iam/admin}.
 */
@RestController
@RequestMapping("/api/iam/admin/organizadores")
class AdminOrganizadorController {

  static final int MAX_PAGE_SIZE = 100;

  private final OrganizadorService service;

  AdminOrganizadorController(OrganizadorService service) {
    this.service = service;
  }

  /** Requests oldest first, optionally only those in one state. */
  @GetMapping
  PaginaResponse<OrganizadorResponse> listar(
      @RequestParam(required = false) EstadoOrganizador estado,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new BadRequestException("page must be >= 0 and size between 1 and " + MAX_PAGE_SIZE);
    }
    return PaginaResponse.de(service.listar(estado, page, size), OrganizadorResponse::de);
  }

  /** Approves the request; its person gets the ORGANIZADOR role. */
  @PostMapping("/{id}/aprovar")
  OrganizadorResponse aprovar(@PathVariable UUID id) {
    return OrganizadorResponse.de(service.aprovar(id));
  }

  /** Suspends the request; its person loses the ORGANIZADOR role. */
  @PostMapping("/{id}/suspender")
  OrganizadorResponse suspender(@PathVariable UUID id) {
    return OrganizadorResponse.de(service.suspender(id));
  }
}
