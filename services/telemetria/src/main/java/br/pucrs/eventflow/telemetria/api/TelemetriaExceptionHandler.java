package br.pucrs.eventflow.telemetria.api;

import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Translates validation and deserialization errors into 400 responses. */
@RestControllerAdvice
class TelemetriaExceptionHandler {

  @ExceptionHandler(TelemetriaInvalidaException.class)
  ResponseEntity<ErroResponse> invalidTelemetry(TelemetriaInvalidaException error) {
    return ResponseEntity.badRequest().body(new ErroResponse(error.getMessage()));
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<ErroResponse> unreadableBody() {
    return ResponseEntity.badRequest().body(new ErroResponse("Invalid JSON payload"));
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ResponseEntity<ErroResponse> invalidParameter(MethodArgumentTypeMismatchException error) {
    return ResponseEntity.badRequest()
        .body(new ErroResponse("Invalid parameter: " + error.getName()));
  }
}
