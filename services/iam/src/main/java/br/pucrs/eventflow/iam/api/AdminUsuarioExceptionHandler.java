package br.pucrs.eventflow.iam.api;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.UsuarioNaoEncontradoException;
import br.pucrs.eventflow.iam.domain.PapelNaoGerenciavelException;
import br.pucrs.eventflow.iam.domain.PropriaContaException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Maps the exceptions of the user management routes to the error bodies of the API (design D6 of
 * US-16), in the same shape as the organizer routes. Never leaks internals.
 */
@RestControllerAdvice(assignableTypes = AdminUsuarioController.class)
class AdminUsuarioExceptionHandler {

  private static final Logger LOG = LoggerFactory.getLogger(AdminUsuarioExceptionHandler.class);

  @ExceptionHandler(UsuarioNaoEncontradoException.class)
  ResponseEntity<ErroResponse> naoEncontrado() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(ErroResponse.simples("USUARIO_NAO_ENCONTRADO", "Conta não encontrada."));
  }

  @ExceptionHandler(PapelNaoGerenciavelException.class)
  ResponseEntity<ErroResponse> papelNaoGerenciavel(PapelNaoGerenciavelException e) {
    LOG.info("Role change refused: {}", e.getMessage());
    return ResponseEntity.status(422)
        .body(
            ErroResponse.simples(
                "PAPEL_NAO_GERENCIAVEL",
                "Só os papéis Operador e Admin são alterados pela gestão de usuários."));
  }

  @ExceptionHandler(PropriaContaException.class)
  ResponseEntity<ErroResponse> propriaConta(PropriaContaException e) {
    LOG.info("Action on the own account refused: {}", e.getMessage());
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            ErroResponse.simples(
                "PROPRIA_CONTA",
                "Você não pode remover o próprio papel de Admin nem bloquear a própria conta."));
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

  @ExceptionHandler({BadRequestException.class, MethodArgumentTypeMismatchException.class})
  ResponseEntity<ErroResponse> requisicao() {
    return ResponseEntity.badRequest()
        .body(ErroResponse.simples("REQUISICAO_INVALIDA", "A requisição está malformada."));
  }
}
