package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.CnpjDuplicadoException;
import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.SolicitacaoExistenteException;
import br.pucrs.eventflow.iam.application.SolicitacaoNaoEncontradaException;
import br.pucrs.eventflow.iam.domain.CnpjInvalidoException;
import br.pucrs.eventflow.iam.domain.SolicitacaoInvalidaException;
import br.pucrs.eventflow.iam.domain.TransicaoInvalidaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Maps the exceptions of the organizer routes to the error bodies of the API (design D7 of US-15).
 * Never leaks internals. The session routes keep their own handling.
 */
@RestControllerAdvice(
    assignableTypes = {OrganizadorController.class, AdminOrganizadorController.class})
class OrganizadorExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(OrganizadorExceptionHandler.class);

  @ExceptionHandler(SolicitacaoInvalidaException.class)
  ResponseEntity<ErroResponse> invalida(SolicitacaoInvalidaException e) {
    return ResponseEntity.badRequest()
        .body(
            new ErroResponse(
                "SOLICITACAO_INVALIDA", "Há campos inválidos na solicitação.", e.campos()));
  }

  @ExceptionHandler(CnpjInvalidoException.class)
  ResponseEntity<ErroResponse> cnpjInvalido() {
    return ResponseEntity.badRequest()
        .body(ErroResponse.simples("CNPJ_INVALIDO", "CNPJ inválido. Confira os dígitos."));
  }

  @ExceptionHandler(CnpjDuplicadoException.class)
  ResponseEntity<ErroResponse> cnpjDuplicado() {
    return conflict("CNPJ_DUPLICADO", "Este CNPJ já tem uma solicitação de credenciamento.");
  }

  @ExceptionHandler(SolicitacaoExistenteException.class)
  ResponseEntity<ErroResponse> existente() {
    return conflict("SOLICITACAO_EXISTENTE", "Você já tem uma solicitação de credenciamento.");
  }

  @ExceptionHandler(SolicitacaoNaoEncontradaException.class)
  ResponseEntity<ErroResponse> naoEncontrada() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(
            ErroResponse.simples(
                "SOLICITACAO_NAO_ENCONTRADA", "Solicitação de credenciamento não encontrada."));
  }

  @ExceptionHandler(TransicaoInvalidaException.class)
  ResponseEntity<ErroResponse> transicao(TransicaoInvalidaException e) {
    LOG.info("Decision refused: {}", e.getMessage());
    return conflict(
        "TRANSICAO_INVALIDA", "Essa decisão não é permitida na situação atual da solicitação.");
  }

  @ExceptionHandler(IdentityProviderUnavailableException.class)
  ResponseEntity<ErroResponse> indisponivel(IdentityProviderUnavailableException e) {
    LOG.warn("Identity provider unavailable", e);
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
        .body(
            ErroResponse.simples(
                "PROVEDOR_INDISPONIVEL",
                "O provedor de identidade está indisponível. Tente novamente em instantes."));
  }

  @ExceptionHandler({
    BadRequestException.class,
    HttpMessageNotReadableException.class,
    MissingServletRequestParameterException.class,
    MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ErroResponse> requisicao() {
    return ResponseEntity.badRequest()
        .body(ErroResponse.simples("REQUISICAO_INVALIDA", "A requisição está malformada."));
  }

  private static ResponseEntity<ErroResponse> conflict(String codigo, String mensagem) {
    return ResponseEntity.status(HttpStatus.CONFLICT).body(ErroResponse.simples(codigo, mensagem));
  }
}
