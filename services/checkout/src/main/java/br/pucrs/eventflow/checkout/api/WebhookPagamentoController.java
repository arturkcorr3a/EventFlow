package br.pucrs.eventflow.checkout.api;

import br.pucrs.eventflow.checkout.application.NotificacaoPagamento;
import br.pucrs.eventflow.checkout.application.NotificacaoPagamentoService;
import br.pucrs.eventflow.checkout.application.WebhookSignature;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.math.BigDecimal;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The payment webhook of the gateway (US-30, design D4 to D6), on the internal network and outside
 * {@code /api/**}, so the API Gateway does not route it. No token: the body is authenticated by its
 * HMAC-SHA256 signature, checked over the bytes received before they are read as JSON.
 */
@RestController
class WebhookPagamentoController {

  /** Path called by the gateway; {@code urlRetorno} of the charges. */
  static final String PATH = "/internal/webhooks/pagamentos";

  private static final Logger LOG = LoggerFactory.getLogger(WebhookPagamentoController.class);

  private final NotificacaoPagamentoService service;
  private final WebhookSignature signature;
  private final JsonMapper json;

  WebhookPagamentoController(
      NotificacaoPagamentoService service, WebhookSignature signature, JsonMapper json) {
    this.service = service;
    this.signature = signature;
    this.json = json;
  }

  /** {@code 401} without a valid signature, {@code 400} for a body that is not a webhook. */
  @PostMapping(PATH)
  ResponseEntity<?> receber(
      @RequestHeader(name = WebhookSignature.HEADER, required = false) String assinatura,
      @RequestBody(required = false) byte[] corpo) {
    byte[] bytes = corpo == null ? new byte[0] : corpo;
    if (!signature.isValid(bytes, assinatura)) {
      LOG.warn("Payment webhook refused: missing or invalid signature");
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
          .body(new ErroResponse("ASSINATURA_INVALIDA", "Assinatura do webhook inválida."));
    }
    NotificacaoPagamento notificacao;
    try {
      notificacao = json.readValue(bytes, WebhookJson.class).toNotificacao();
    } catch (JacksonException e) {
      throw new IllegalArgumentException("malformed payment webhook", e);
    }
    NotificacaoPagamentoService.Efeito efeito = service.processar(notificacao);
    return ResponseEntity.ok(new Recebido(efeito.name()));
  }

  /** Body of the webhook (README of the payment simulator, "Webhook"). */
  @JsonIgnoreProperties(ignoreUnknown = true)
  record WebhookJson(
      String webhookId,
      String transacaoId,
      String referencia,
      String estado,
      String motivo,
      BigDecimal valor,
      Instant ocorridoEm) {

    NotificacaoPagamento toNotificacao() {
      if (estado == null) {
        throw new IllegalArgumentException("estado is required");
      }
      return new NotificacaoPagamento(
          webhookId,
          transacaoId,
          referencia,
          NotificacaoPagamento.Resultado.valueOf(estado),
          motivo,
          valor,
          ocorridoEm);
    }
  }

  /** Answer to the gateway: what the webhook did, for its logs and the tests. */
  record Recebido(String efeito) {}
}
