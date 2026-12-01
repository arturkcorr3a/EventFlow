package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.AuditoriaFiltro;
import br.pucrs.eventflow.iam.application.AuditoriaService;
import br.pucrs.eventflow.iam.application.Pagina;
import br.pucrs.eventflow.iam.application.RegistroAuditoria;
import br.pucrs.eventflow.iam.domain.TipoAuditoria;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Search of the credential audit trail by the Admin (US-17). The {@code ADMIN} role is required by
 * the security configuration for every route under {@code /api/iam/admin}.
 */
@RestController
@RequestMapping("/api/iam/admin/auditoria")
class AuditoriaController {

  private final AuditoriaService auditoriaService;

  AuditoriaController(AuditoriaService auditoriaService) {
    this.auditoriaService = auditoriaService;
  }

  /**
   * Records latest first. {@code usuario} is an e-mail or an id; {@code de} (inclusive) and {@code
   * ate} (exclusive) are ISO-8601 instants with an offset.
   */
  @GetMapping
  PaginaResposta search(
      @RequestParam(required = false) String usuario,
      @RequestParam(required = false) String tipo,
      @RequestParam(required = false) String de,
      @RequestParam(required = false) String ate,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    AuditoriaFiltro filtro =
        new AuditoriaFiltro(usuario, tipo(tipo), instant("de", de), instant("ate", ate));
    return PaginaResposta.of(auditoriaService.search(filtro, page, size));
  }

  /** A page of records, in the format the other services of the platform answer. */
  record PaginaResposta(
      List<RegistroAuditoria> itens, long total, int page, int size, int totalPages) {

    static PaginaResposta of(Pagina<RegistroAuditoria> pagina) {
      return new PaginaResposta(
          pagina.itens(), pagina.total(), pagina.page(), pagina.size(), pagina.totalPages());
    }
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail invalid(IllegalArgumentException e) {
    return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ProblemDetail invalid(MethodArgumentTypeMismatchException e) {
    return ProblemDetail.forStatusAndDetail(
        HttpStatus.BAD_REQUEST, e.getName() + " must be a number");
  }

  private static TipoAuditoria tipo(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return TipoAuditoria.valueOf(value);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("Unknown tipo: " + value, e);
    }
  }

  private static Instant instant(String name, String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return OffsetDateTime.parse(value).toInstant();
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException(name + " must be an ISO-8601 instant with an offset", e);
    }
  }
}
