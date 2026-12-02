package br.pucrs.eventflow.checkout.api;

import br.pucrs.eventflow.checkout.application.GatewayPagamentoIndisponivelException;
import br.pucrs.eventflow.checkout.application.IdempotencyKeyException;
import br.pucrs.eventflow.checkout.application.InventarioIndisponivelException;
import br.pucrs.eventflow.checkout.application.PagamentoEmAndamentoException;
import br.pucrs.eventflow.checkout.application.PagamentoFalhouException;
import br.pucrs.eventflow.checkout.application.PedidoEncerradoException;
import br.pucrs.eventflow.checkout.application.PedidoJaExisteException;
import br.pucrs.eventflow.checkout.application.PedidoNaoEncontradoException;
import br.pucrs.eventflow.checkout.application.PrazoPagamentoEncerradoException;
import br.pucrs.eventflow.checkout.application.ReservaDeOutroUsuarioException;
import br.pucrs.eventflow.checkout.application.ReservaIndisponivelException;
import br.pucrs.eventflow.checkout.application.ReservaNaoEncontradaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Maps application exceptions to the error bodies of the API (US-27, design D10). */
@RestControllerAdvice
class ApiExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

  @ExceptionHandler(PedidoNaoEncontradoException.class)
  ResponseEntity<ErroResponse> pedidoNaoEncontrado() {
    return erro(HttpStatus.NOT_FOUND, "PEDIDO_NAO_ENCONTRADO", "Pedido não encontrado.");
  }

  @ExceptionHandler(PedidoJaExisteException.class)
  ResponseEntity<ErroResponse> pedidoJaExiste() {
    return erro(HttpStatus.CONFLICT, "PEDIDO_JA_EXISTE", "Já existe um pedido para esta reserva.");
  }

  @ExceptionHandler(ReservaNaoEncontradaException.class)
  ResponseEntity<ErroResponse> reservaNaoEncontrada() {
    return erro(HttpStatus.NOT_FOUND, "RESERVA_NAO_ENCONTRADA", "Reserva não encontrada.");
  }

  @ExceptionHandler(ReservaDeOutroUsuarioException.class)
  ResponseEntity<ErroResponse> reservaDeOutroUsuario() {
    return erro(
        HttpStatus.FORBIDDEN, "RESERVA_DE_OUTRO_USUARIO", "Esta reserva pertence a outro usuário.");
  }

  @ExceptionHandler(ReservaIndisponivelException.class)
  ResponseEntity<ErroResponse> reservaIndisponivel() {
    return erro(
        HttpStatus.CONFLICT,
        "RESERVA_INDISPONIVEL",
        "A reserva não está mais disponível para compra.");
  }

  /** Same codes as the payment simulator (US-28, design D10). */
  @ExceptionHandler(IdempotencyKeyException.class)
  ResponseEntity<ErroResponse> idempotencyKey(IdempotencyKeyException e) {
    return switch (e.reason()) {
      case MISSING ->
          erro(
              HttpStatus.BAD_REQUEST,
              "IDEMPOTENCY_KEY_AUSENTE",
              "Envie o cabeçalho Idempotency-Key.");
      case INVALID ->
          erro(
              HttpStatus.BAD_REQUEST,
              "IDEMPOTENCY_KEY_INVALIDA",
              "O cabeçalho Idempotency-Key deve ter até 255 caracteres.");
      case REUSED ->
          erro(
              HttpStatus.UNPROCESSABLE_CONTENT,
              "IDEMPOTENCY_KEY_REUSADA",
              "Esta Idempotency-Key já foi usada com outro corpo.");
      case IN_PROGRESS ->
          erro(
              HttpStatus.CONFLICT,
              "IDEMPOTENCY_KEY_EM_PROCESSAMENTO",
              "Uma requisição com esta Idempotency-Key ainda está em processamento.");
    };
  }

  @ExceptionHandler(InventarioIndisponivelException.class)
  ResponseEntity<ErroResponse> inventarioIndisponivel(InventarioIndisponivelException e) {
    LOG.warn("Order not created: {}", e.getMessage());
    return erro(
        HttpStatus.SERVICE_UNAVAILABLE,
        "INVENTARIO_INDISPONIVEL",
        "Não foi possível consultar a reserva agora. Tente de novo em instantes.");
  }

  @ExceptionHandler(PagamentoEmAndamentoException.class)
  ResponseEntity<ErroResponse> pagamentoEmAndamento() {
    return erro(
        HttpStatus.CONFLICT,
        "PAGAMENTO_EM_ANDAMENTO",
        "Já existe um pagamento em andamento para este pedido.");
  }

  @ExceptionHandler(PedidoEncerradoException.class)
  ResponseEntity<ErroResponse> pedidoEncerrado() {
    return erro(HttpStatus.CONFLICT, "PEDIDO_ENCERRADO", "Este pedido já foi pago ou expirou.");
  }

  @ExceptionHandler(PrazoPagamentoEncerradoException.class)
  ResponseEntity<ErroResponse> prazoPagamentoEncerrado() {
    return erro(
        HttpStatus.CONFLICT,
        "PRAZO_PAGAMENTO_ENCERRADO",
        "O prazo da reserva está no fim e não dá mais para iniciar o pagamento.");
  }

  /** Circuit open, or the charge did not reach the gateway (US-30, design D8). */
  @ExceptionHandler(GatewayPagamentoIndisponivelException.class)
  ResponseEntity<ErroResponse> gatewayIndisponivel(GatewayPagamentoIndisponivelException e) {
    LOG.warn("Payment not started: {}", e.getMessage());
    return erro(
        HttpStatus.SERVICE_UNAVAILABLE,
        "GATEWAY_PAGAMENTO_INDISPONIVEL",
        "O pagamento está indisponível agora. Tente de novo em instantes.");
  }

  /** The gateway answered an error: nothing was charged and the order is RESERVADO again. */
  @ExceptionHandler(PagamentoFalhouException.class)
  ResponseEntity<ErroResponse> pagamentoFalhou(PagamentoFalhouException e) {
    LOG.warn("Payment failed: {}", e.getMessage());
    return erro(
        HttpStatus.BAD_GATEWAY,
        "PAGAMENTO_FALHOU",
        "O pagamento não foi processado e nada foi cobrado. Tente de novo.");
  }

  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    MethodArgumentTypeMismatchException.class,
    IllegalArgumentException.class
  })
  ResponseEntity<ErroResponse> requisicaoInvalida() {
    return erro(HttpStatus.BAD_REQUEST, "REQUISICAO_INVALIDA", "A requisição está malformada.");
  }

  private static ResponseEntity<ErroResponse> erro(
      HttpStatus status, String codigo, String mensagem) {
    return ResponseEntity.status(status).body(new ErroResponse(codigo, mensagem));
  }
}
