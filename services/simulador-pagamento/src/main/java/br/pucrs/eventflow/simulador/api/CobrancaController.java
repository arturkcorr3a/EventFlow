package br.pucrs.eventflow.simulador.api;

import br.pucrs.eventflow.simulador.application.CobrancaService;
import br.pucrs.eventflow.simulador.application.EntregaWebhook;
import br.pucrs.eventflow.simulador.application.EstornoConcluido;
import br.pucrs.eventflow.simulador.application.EstornoService;
import br.pucrs.eventflow.simulador.domain.DadosCobranca;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Charges of the simulated payment gateway (contract in the README of the service). */
@RestController
@RequestMapping(CobrancaController.PATH)
class CobrancaController {

  static final String PATH = "/api/simulador-pagamento/cobrancas";
  static final String IDEMPOTENCY_KEY = "Idempotency-Key";
  static final String REPLAYED = "Idempotent-Replayed";

  private final CobrancaService service;
  private final EstornoService estornos;

  CobrancaController(CobrancaService service, EstornoService estornos) {
    this.service = service;
    this.estornos = estornos;
  }

  @PostMapping
  ResponseEntity<CobrancaAceitaResponse> criar(
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey,
      @RequestBody CobrancaRequest body) {
    CobrancaService.Resultado resultado =
        service.criar(
            idempotencyKey,
            DadosCobranca.validar(
                body.referencia(), body.valor(), body.numeroCartao(), body.urlRetorno()));
    CobrancaAceitaResponse response = CobrancaAceitaResponse.de(resultado.cobranca());
    ResponseEntity.BodyBuilder builder =
        ResponseEntity.status(HttpStatus.ACCEPTED)
            .location(URI.create(PATH + "/" + response.transacaoId()));
    if (resultado.replayed()) {
      builder.header(REPLAYED, "true");
    }
    return builder.body(response);
  }

  @GetMapping("/{transacaoId}")
  CobrancaResponse buscar(@PathVariable UUID transacaoId) {
    return CobrancaResponse.de(service.buscar(transacaoId));
  }

  /** Refunds an approved charge, once per {@code Idempotency-Key} (US-30). No webhook is sent. */
  @PostMapping("/{transacaoId}/estornos")
  ResponseEntity<EstornoConcluido> estornar(
      @PathVariable UUID transacaoId,
      @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String idempotencyKey) {
    EstornoService.Resultado resultado = estornos.estornar(idempotencyKey, transacaoId);
    ResponseEntity.BodyBuilder builder = ResponseEntity.ok();
    if (resultado.replayed()) {
      builder.header(REPLAYED, "true");
    }
    return builder.body(resultado.estorno());
  }

  @PostMapping("/{transacaoId}/webhook/reenvios")
  EntregaWebhook reenviar(@PathVariable UUID transacaoId) {
    return service.reenviarWebhook(transacaoId);
  }
}
