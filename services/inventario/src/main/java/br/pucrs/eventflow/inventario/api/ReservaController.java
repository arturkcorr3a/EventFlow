package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.CancelamentoReservaService;
import br.pucrs.eventflow.inventario.application.ReservaService;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.SolicitacaoReserva;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Temporary reservations of places (US-23, design D5; cancellation from US-25). */
@RestController
@RequestMapping("/api/inventario/reservas")
class ReservaController {

  private final ReservaService reservaService;
  private final CancelamentoReservaService cancelamentoService;

  ReservaController(ReservaService reservaService, CancelamentoReservaService cancelamentoService) {
    this.reservaService = reservaService;
    this.cancelamentoService = cancelamentoService;
  }

  @PostMapping
  ResponseEntity<ReservaResponse> reserve(
      @AuthenticationPrincipal Jwt token, @RequestBody ReservaRequest request) {
    Reserva reserva = reservaService.reserve(Tokens.userId(token), request.toSolicitacao());
    return ResponseEntity.created(URI.create("/api/inventario/reservas/" + reserva.id()))
        .body(ReservaResponse.of(reserva));
  }

  @GetMapping("/{reservaId}")
  ReservaResponse find(@AuthenticationPrincipal Jwt token, @PathVariable UUID reservaId) {
    return ReservaResponse.of(reservaService.find(reservaId, Tokens.userId(token)));
  }

  /** The owner gives up an open reservation (US-25, design D1). */
  @PostMapping("/{reservaId}/cancelamento")
  ReservaResponse cancel(@AuthenticationPrincipal Jwt token, @PathVariable UUID reservaId) {
    return ReservaResponse.of(cancelamentoService.cancel(reservaId, Tokens.userId(token)));
  }

  /** Body of {@code POST /api/inventario/reservas}. */
  record ReservaRequest(UUID eventoId, List<UUID> assentoIds, List<PistaRequest> pista) {

    SolicitacaoReserva toSolicitacao() {
      List<SolicitacaoReserva.QuantidadePista> quantidades =
          pista == null
              ? List.of()
              : pista.stream()
                  .map(
                      item ->
                          item == null
                              ? null
                              : new SolicitacaoReserva.QuantidadePista(
                                  item.setorId(), item.quantidade()))
                  .toList();
      return new SolicitacaoReserva(eventoId, assentoIds, quantidades);
    }
  }

  /** Places asked in a standing sector. */
  record PistaRequest(UUID setorId, int quantidade) {}

  /** A reservation as returned by the API. */
  record ReservaResponse(
      UUID id,
      UUID eventoId,
      String estado,
      Instant criadaEm,
      Instant expiraEm,
      Instant encerradaEm,
      BigDecimal valorTotal,
      List<ItemResponse> itens) {

    static ReservaResponse of(Reserva reserva) {
      return new ReservaResponse(
          reserva.id(),
          reserva.eventoId(),
          reserva.estado().name(),
          reserva.criadaEm(),
          reserva.expiraEm(),
          reserva.encerradaEm(),
          reserva.valorTotal(),
          reserva.itens().stream()
              .map(
                  item ->
                      new ItemResponse(
                          item.setorId(), item.loteId(), item.assentoId(), item.precoUnitario()))
              .toList());
    }
  }

  /** One place of a reservation. */
  record ItemResponse(UUID setorId, UUID loteId, UUID assentoId, BigDecimal precoUnitario) {}
}
