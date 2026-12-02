package br.pucrs.eventflow.simulador.api;

import br.pucrs.eventflow.simulador.application.ConfiguracaoService;
import br.pucrs.eventflow.simulador.domain.ConfiguracaoSimulador;
import br.pucrs.eventflow.simulador.domain.ModoSimulacao;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Runtime configuration of the simulator: mode and delays (design D3 and D4). */
@RestController
@RequestMapping("/api/simulador-pagamento/configuracao")
class ConfiguracaoController {

  private final ConfiguracaoService service;

  ConfiguracaoController(ConfiguracaoService service) {
    this.service = service;
  }

  @GetMapping
  ConfiguracaoResponse atual() {
    return ConfiguracaoResponse.de(service.atual());
  }

  /** Replaces the configuration; an omitted field takes its initial value. */
  @PutMapping
  ConfiguracaoResponse alterar(@RequestBody ConfiguracaoRequest body) {
    return ConfiguracaoResponse.de(
        service.alterar(body.modo(), body.atrasoRespostaMs(), body.atrasoWebhookMs()));
  }

  /** Restores the initial configuration, from the environment. */
  @DeleteMapping
  ConfiguracaoResponse restaurar() {
    return ConfiguracaoResponse.de(service.restaurar());
  }

  /** Body of the {@code PUT}; every field is optional. */
  record ConfiguracaoRequest(String modo, Long atrasoRespostaMs, Long atrasoWebhookMs) {}

  /** Configuration in force. */
  record ConfiguracaoResponse(ModoSimulacao modo, long atrasoRespostaMs, long atrasoWebhookMs) {

    static ConfiguracaoResponse de(ConfiguracaoSimulador config) {
      return new ConfiguracaoResponse(
          config.modo(), config.atrasoResposta().toMillis(), config.atrasoWebhook().toMillis());
    }
  }
}
