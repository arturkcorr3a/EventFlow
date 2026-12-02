package br.pucrs.eventflow.checkout.api;

import br.pucrs.eventflow.checkout.application.IdempotencyKey;
import br.pucrs.eventflow.checkout.application.IdempotencyOperation;
import br.pucrs.eventflow.checkout.application.PagamentoIniciado;
import br.pucrs.eventflow.checkout.application.PagamentoService;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Payment of an order of the customer (US-30, design D8), once per {@code Idempotency-Key}
 * (operation {@code PAGAR_PEDIDO}). The answer is {@code 202}: the result comes later by webhook
 * and shows up in the order.
 */
@RestController
class PagamentoController {

  /** Same rule as the payment simulator: 12 to 19 digits, no spaces. */
  private static final Pattern NUMERO_CARTAO = Pattern.compile("\\d{12,19}");

  private final PagamentoService service;
  private final IdempotentRequests idempotentRequests;

  PagamentoController(PagamentoService service, IdempotentRequests idempotentRequests) {
    this.service = service;
    this.idempotentRequests = idempotentRequests;
  }

  /**
   * Starts the payment. Checked in this sequence: token (401), key (400), body (400), then the key
   * is claimed; the canonical request has the order of the path, so that the same key for another
   * order is a reuse (422).
   */
  @PostMapping(PedidoController.PATH + "/{pedidoId}/pagamentos")
  ResponseEntity<?> pagar(
      @AuthenticationPrincipal Jwt token,
      @PathVariable UUID pedidoId,
      @RequestHeader(name = IdempotentRequests.HEADER, required = false) String idempotencyKey,
      @RequestBody PagamentoRequest request) {
    UUID clienteId = Tokens.userId(token);
    IdempotencyKey key =
        IdempotencyKey.of(clienteId, IdempotencyOperation.PAGAR_PEDIDO, idempotencyKey);
    if (request == null
        || request.numeroCartao() == null
        || !NUMERO_CARTAO.matcher(request.numeroCartao()).matches()) {
      throw new IllegalArgumentException("numeroCartao must have 12 to 19 digits");
    }
    return idempotentRequests.<PagamentoIniciado>execute(
        key,
        new CanonicalRequest(pedidoId, request.numeroCartao()),
        completion -> service.iniciar(pedidoId, clienteId, request.numeroCartao(), completion),
        iniciado -> ResponseEntity.status(HttpStatus.ACCEPTED).body(Response.of(iniciado)),
        null);
  }

  /** Body of the payment: the test card of the simulator. */
  record PagamentoRequest(String numeroCartao) {

    @Override
    public String toString() {
      return "PagamentoRequest[numeroCartao=****]";
    }
  }

  /** What the hash of the {@code Idempotency-Key} covers: the order and the body. */
  record CanonicalRequest(UUID pedidoId, String numeroCartao) {}

  /** The started attempt and the state of the order. */
  record Response(PagamentoResponse pagamento, String pedidoEstado) {

    static Response of(PagamentoIniciado iniciado) {
      return new Response(
          PagamentoResponse.of(iniciado.pagamento()), iniciado.pedidoEstado().name());
    }
  }
}
