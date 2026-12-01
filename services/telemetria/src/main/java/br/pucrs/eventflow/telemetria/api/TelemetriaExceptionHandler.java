package br.pucrs.eventflow.telemetria.api;

import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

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
}
