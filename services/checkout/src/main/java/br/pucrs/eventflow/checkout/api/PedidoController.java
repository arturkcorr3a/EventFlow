package br.pucrs.eventflow.checkout.api;

import br.pucrs.eventflow.checkout.application.IdempotencyKey;
import br.pucrs.eventflow.checkout.application.IdempotencyOperation;
import br.pucrs.eventflow.checkout.application.PagamentoService;
import br.pucrs.eventflow.checkout.application.PedidoDetalhado;
import br.pucrs.eventflow.checkout.application.PedidoService;
import br.pucrs.eventflow.checkout.domain.DadosCliente;
import br.pucrs.eventflow.checkout.domain.ItemPedido;
import br.pucrs.eventflow.checkout.domain.Pedido;
import br.pucrs.eventflow.checkout.domain.TransicaoPedido;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Orders of the customer (US-27, design D10). The creation route requires an {@code
 * Idempotency-Key} (US-28): a repetition receives the original response, a complete JSON body.
 */
@RestController
@RequestMapping(PedidoController.PATH)
class PedidoController {

  /** Base path of the orders. */
  static final String PATH = "/api/checkout/pedidos";

  private final PedidoService service;
  private final PagamentoService pagamentos;
  private final IdempotentRequests idempotentRequests;

  PedidoController(
      PedidoService service, PagamentoService pagamentos, IdempotentRequests idempotentRequests) {
    this.service = service;
    this.pagamentos = pagamentos;
    this.idempotentRequests = idempotentRequests;
  }

  /**
   * Creates the order of a reservation of the customer, already confirmed (RESERVADO), once per
   * {@code Idempotency-Key} (US-28). The order is checked in this sequence: token (401), key (400),
   * body (400), then the key is claimed.
   */
  @PostMapping
  ResponseEntity<?> criar(
      @AuthenticationPrincipal Jwt token,
      @RequestHeader(name = IdempotentRequests.HEADER, required = false) String idempotencyKey,
      @RequestBody PedidoRequest request) {
    DadosCliente cliente = Tokens.cliente(token);
    IdempotencyKey key =
        IdempotencyKey.of(cliente.id(), IdempotencyOperation.CRIAR_PEDIDO, idempotencyKey);
    if (request == null || request.reservaId() == null) {
      throw new IllegalArgumentException("reservaId is required");
    }
    return idempotentRequests.<PedidoDetalhado>execute(
        key,
        request,
        completion ->
            service.criar(cliente, request.reservaId(), token.getTokenValue(), completion),
        pedido ->
            ResponseEntity.created(location(pedido.pedido().id()))
                .body(PedidoResponse.of(pedido, List.of())),
        body -> location(UUID.fromString(body.path("id").asString())));
  }

  private static URI location(UUID pedidoId) {
    return URI.create(PATH + "/" + pedidoId);
  }

  /**
   * The order with its accepted transitions and its payment attempts (US-30), for its customer
   * only.
   */
  @GetMapping("/{pedidoId}")
  PedidoResponse find(@AuthenticationPrincipal Jwt token, @PathVariable UUID pedidoId) {
    PedidoDetalhado pedido = service.find(pedidoId, Tokens.userId(token));
    return PedidoResponse.of(
        pedido, pagamentos.listar(pedidoId).stream().map(PagamentoResponse::of).toList());
  }

  /** Body of {@code POST /api/checkout/pedidos}. */
  record PedidoRequest(UUID reservaId) {}

  /** An order as returned by the API. */
  record PedidoResponse(
      UUID id,
      UUID reservaId,
      String estado,
      BigDecimal valorTotal,
      Instant expiraEm,
      Instant criadoEm,
      EventoResponse evento,
      List<ItemResponse> itens,
      List<TransicaoResponse> historico,
      List<PagamentoResponse> pagamentos) {

    static PedidoResponse of(PedidoDetalhado detalhado, List<PagamentoResponse> pagamentos) {
      Pedido pedido = detalhado.pedido();
      return new PedidoResponse(
          pedido.id(),
          pedido.reservaId(),
          pedido.estado().name(),
          pedido.valorTotal(),
          pedido.expiraEm(),
          pedido.criadoEm(),
          new EventoResponse(
              pedido.evento().id(),
              pedido.evento().nome(),
              pedido.evento().dataHora(),
              pedido.evento().local()),
          pedido.itens().stream().map(ItemResponse::of).toList(),
          detalhado.transicoesAceitas().stream().map(TransicaoResponse::of).toList(),
          pagamentos);
    }
  }

  /** The event of the order, as copied when it was created. */
  record EventoResponse(UUID id, String nome, Instant dataHora, String local) {}

  /** One place of the order; the seat fields are null in a standing sector. */
  record ItemResponse(
      UUID id,
      UUID setorId,
      String setorNome,
      UUID assentoId,
      String assentoRotulo,
      BigDecimal precoUnitario) {

    static ItemResponse of(ItemPedido item) {
      return new ItemResponse(
          item.id(),
          item.setorId(),
          item.setorNome(),
          item.assentoId(),
          item.assentoRotulo(),
          item.precoUnitario());
    }
  }

  /** An accepted transition of the order. */
  record TransicaoResponse(
      String estadoOrigem, String estadoDestino, String motivo, Instant ocorridoEm) {

    static TransicaoResponse of(TransicaoPedido transicao) {
      return new TransicaoResponse(
          transicao.origem().name(),
          transicao.destino().name(),
          transicao.motivo().name(),
          transicao.ocorridoEm());
    }
  }
}
