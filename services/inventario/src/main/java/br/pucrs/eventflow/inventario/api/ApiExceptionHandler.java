package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.EventoNaoEncontradoException;
import br.pucrs.eventflow.inventario.application.ImagemRejeitadaException;
import br.pucrs.eventflow.inventario.application.NotOwnerException;
import br.pucrs.eventflow.inventario.application.ReservaNaoEncontradaException;
import br.pucrs.eventflow.inventario.application.ReservationConflictException;
import br.pucrs.eventflow.inventario.application.ReservationRejectedException;
import br.pucrs.eventflow.inventario.domain.AssentoEmUsoException;
import br.pucrs.eventflow.inventario.domain.ConflitoDeLoteException;
import br.pucrs.eventflow.inventario.domain.EventoInvalidoException;
import br.pucrs.eventflow.inventario.domain.InvalidReservationRequestException;
import br.pucrs.eventflow.inventario.domain.LoteInvalidoException;
import br.pucrs.eventflow.inventario.domain.MapaInvalidoException;
import br.pucrs.eventflow.inventario.domain.PublicacaoNegadaException;
import br.pucrs.eventflow.inventario.domain.ReservaEncerradaException;
import br.pucrs.eventflow.inventario.domain.TransicaoInvalidaException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/** Maps domain and application exceptions to the error bodies of the API. Never leaks internals. */
@RestControllerAdvice
class ApiExceptionHandler {

  @ExceptionHandler(EventoInvalidoException.class)
  ResponseEntity<ErroResponse> invalido(EventoInvalidoException e) {
    return ResponseEntity.badRequest()
        .body(
            new ErroResponse(
                "EVENTO_INVALIDO", "Há campos inválidos no evento.", e.campos(), null, null, null));
  }

  @ExceptionHandler(EventoNaoEncontradoException.class)
  ResponseEntity<ErroResponse> naoEncontrado() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(ErroResponse.simples("EVENTO_NAO_ENCONTRADO", "Evento não encontrado."));
  }

  // Reservations (US-23, design D5).

  @ExceptionHandler(InvalidReservationRequestException.class)
  ResponseEntity<ErroResponse> reservaInvalida() {
    return ResponseEntity.badRequest()
        .body(ErroResponse.simples("RESERVA_INVALIDA", "O pedido de reserva está incompleto."));
  }

  @ExceptionHandler(ReservationRejectedException.class)
  ResponseEntity<ErroResponse> reservaRecusada() {
    return ResponseEntity.unprocessableEntity()
        .body(
            ErroResponse.simples(
                "RESERVA_RECUSADA", "Esses lugares não estão à venda para este evento."));
  }

  @ExceptionHandler(ReservationConflictException.class)
  ResponseEntity<ConflitoReservaResponse> lugaresIndisponiveis(ReservationConflictException e) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            new ConflitoReservaResponse(
                "LUGARES_INDISPONIVEIS",
                "Alguns lugares não estão mais disponíveis.",
                e.assentosEmConflito(),
                e.setoresSemDisponibilidade()));
  }

  @ExceptionHandler(ReservaNaoEncontradaException.class)
  ResponseEntity<ErroResponse> reservaNaoEncontrada() {
    return ResponseEntity.status(HttpStatus.NOT_FOUND)
        .body(ErroResponse.simples("RESERVA_NAO_ENCONTRADA", "Reserva não encontrada."));
  }

  @ExceptionHandler(NotOwnerException.class)
  ResponseEntity<ErroResponse> reservaDeOutroUsuario() {
    return ResponseEntity.status(HttpStatus.FORBIDDEN)
        .body(
            ErroResponse.simples(
                "RESERVA_DE_OUTRO_USUARIO", "Esta reserva pertence a outro usuário."));
  }

  /** A paid, closed or overdue reservation cannot be cancelled (US-25, design D3). */
  @ExceptionHandler(ReservaEncerradaException.class)
  ResponseEntity<ErroResponse> reservaEncerrada() {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            ErroResponse.simples(
                "RESERVA_ENCERRADA", "Esta reserva não está mais aberta para cancelamento."));
  }

  /** Body of a 409 on a reservation: the places that are not available. */
  record ConflitoReservaResponse(
      String codigo,
      String mensagem,
      List<UUID> assentosEmConflito,
      List<UUID> setoresSemDisponibilidade) {}

  @ExceptionHandler(TransicaoInvalidaException.class)
  ResponseEntity<ErroResponse> transicao() {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            ErroResponse.simples(
                "TRANSICAO_INVALIDA", "Essa operação não é permitida no estado atual do evento."));
  }

  @ExceptionHandler(PublicacaoNegadaException.class)
  ResponseEntity<ErroResponse> publicacaoNegada(PublicacaoNegadaException e) {
    return ResponseEntity.unprocessableEntity()
        .body(
            new ErroResponse(
                "PUBLICACAO_NEGADA",
                "O evento ainda não pode ser publicado.",
                null,
                e.pendencias(),
                null,
                null));
  }

  @ExceptionHandler(MapaInvalidoException.class)
  ResponseEntity<ErroResponse> mapaInvalido(MapaInvalidoException e) {
    return ResponseEntity.badRequest()
        .body(
            new ErroResponse(
                "MAPA_INVALIDO", "O mapa tem problemas.", null, null, e.problemas(), null));
  }

  @ExceptionHandler(LoteInvalidoException.class)
  ResponseEntity<ErroResponse> loteInvalido(LoteInvalidoException e) {
    return ResponseEntity.badRequest()
        .body(
            new ErroResponse(
                "LOTE_INVALIDO", "O lote tem problemas.", null, null, e.problemas(), null));
  }

  @ExceptionHandler(ConflitoDeLoteException.class)
  ResponseEntity<ErroResponse> conflitoDeLote(ConflitoDeLoteException e) {
    String mensagem =
        switch (e.codigo()) {
          case CAPACIDADE_EXCEDIDA -> "A soma dos lotes passa a capacidade do setor.";
          case PERIODO_SOBREPOSTO -> "O período se sobrepõe a outro lote do setor.";
          case LOTE_COM_VENDAS -> "O lote já tem reservas ou vendas e não pode ser alterado.";
          case SETOR_COM_LOTES -> "Há setores com lotes que não podem ser removidos do mapa.";
          case CAPACIDADE_ABAIXO_DOS_LOTES ->
              "A capacidade de um setor ficaria abaixo da soma dos seus lotes.";
        };
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(ErroResponse.simples(e.codigo().name(), mensagem));
  }

  @ExceptionHandler(AssentoEmUsoException.class)
  ResponseEntity<ErroResponse> assentoEmUso(AssentoEmUsoException e) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            new ErroResponse(
                "ASSENTO_EM_USO",
                "Há assentos reservados ou vendidos que não podem ser removidos.",
                null,
                null,
                null,
                e.assentos().stream().limit(50).toList()));
  }

  @ExceptionHandler(ImagemRejeitadaException.class)
  ResponseEntity<ErroResponse> imagem(ImagemRejeitadaException e) {
    if (e.motivo() == ImagemRejeitadaException.Motivo.TAMANHO_EXCEDIDO) {
      return grande();
    }
    return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
        .body(
            ErroResponse.simples(
                "IMAGEM_TIPO_NAO_SUPORTADO", "Envie uma imagem PNG, JPEG ou WebP."));
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  ResponseEntity<ErroResponse> grande() {
    return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
        .body(ErroResponse.simples("IMAGEM_GRANDE_DEMAIS", "A imagem deve ter no máximo 2 MiB."));
  }

  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    MissingServletRequestPartException.class,
    MissingServletRequestParameterException.class,
    IllegalArgumentException.class,
    org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
  })
  ResponseEntity<ErroResponse> requisicao() {
    return ResponseEntity.badRequest()
        .body(ErroResponse.simples("REQUISICAO_INVALIDA", "A requisição está malformada."));
  }
}
