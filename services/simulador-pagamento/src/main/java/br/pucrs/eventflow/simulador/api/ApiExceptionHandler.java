package br.pucrs.eventflow.simulador.api;

import br.pucrs.eventflow.simulador.application.CobrancaNaoEncontradaException;
import br.pucrs.eventflow.simulador.application.IdempotencyKeyException;
import br.pucrs.eventflow.simulador.application.SimulatedFailureException;
import br.pucrs.eventflow.simulador.domain.CobrancaInvalidaException;
import br.pucrs.eventflow.simulador.domain.CobrancaNaoEstornavelException;
import br.pucrs.eventflow.simulador.domain.CobrancaPendenteException;
import br.pucrs.eventflow.simulador.domain.ConfiguracaoInvalidaException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Maps the exceptions to the error bodies of the API (codes in the README of the service). */
@RestControllerAdvice
class ApiExceptionHandler {

  @ExceptionHandler(CobrancaInvalidaException.class)
  ResponseEntity<ErroResponse> cobrancaInvalida(CobrancaInvalidaException e) {
    return ResponseEntity.badRequest()
        .body(
            new ErroResponse("COBRANCA_INVALIDA", "Há campos inválidos na cobrança.", e.campos()));
  }

  @ExceptionHandler(ConfiguracaoInvalidaException.class)
  ResponseEntity<ErroResponse> configuracaoInvalida(ConfiguracaoInvalidaException e) {
    return ResponseEntity.badRequest()
        .body(
            new ErroResponse(
                "CONFIGURACAO_INVALIDA", "Há campos inválidos na configuração.", e.campos()));
  }

  @ExceptionHandler(IdempotencyKeyException.class)
  ResponseEntity<ErroResponse> idempotencyKey(IdempotencyKeyException e) {
    return switch (e.reason()) {
      case MISSING ->
          ResponseEntity.badRequest()
              .body(
                  ErroResponse.simples(
                      "IDEMPOTENCY_KEY_AUSENTE", "Envie o cabeçalho Idempotency-Key."));
      case INVALID ->
          ResponseEntity.badRequest()
              .body(
                  ErroResponse.simples(
                      "IDEMPOTENCY_KEY_INVALIDA",
                      "O cabeçalho Idempotency-Key deve ter até 255 caracteres."));
      case REUSED ->
          ResponseEntity.unprocessableEntity()
              .body(
                  ErroResponse.simples(
                      "IDEMPOTENCY_KEY_REUSADA",
                      "Esta Idempotency-Key já foi usada com outro corpo."));
      case IN_PROGRESS ->
          ResponseEntity.status(HttpStatus.CONFLICT)
              .body(
                  ErroResponse.simples(
                      "IDEMPOTENCY_KEY_EM_PROCESSAMENTO",
                      "Uma requisição com esta Idempotency-Key ainda está em processamento."));
    };
  }

  @ExceptionHandler(SimulatedFailureException.class)
  ResponseEntity<ErroResponse> falhaSimulada() {
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
        .body(ErroResponse.simples("FALHA_SIMULADA", "Falha simulada do gateway de pagamento."));
  }

  @ExceptionHandler(CobrancaNaoEncontradaException.class)
  ResponseEntity<ErroResponse> naoEncontrada() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(ErroResponse.simples("COBRANCA_NAO_ENCONTRADA", "Cobrança não encontrada."));
  }

  @ExceptionHandler(CobrancaPendenteException.class)
  ResponseEntity<ErroResponse> pendente() {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            ErroResponse.simples(
                "COBRANCA_PENDENTE", "O webhook desta cobrança ainda não foi enviado."));
  }

  @ExceptionHandler(CobrancaNaoEstornavelException.class)
  ResponseEntity<ErroResponse> naoEstornavel() {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            ErroResponse.simples(
                "COBRANCA_NAO_ESTORNAVEL", "Só uma cobrança aprovada pode ser estornada."));
  }

  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    HttpMediaTypeNotSupportedException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ErroResponse> requisicaoInvalida() {
    return ResponseEntity.badRequest()
        .body(ErroResponse.simples("REQUISICAO_INVALIDA", "A requisição está malformada."));
  }
}
