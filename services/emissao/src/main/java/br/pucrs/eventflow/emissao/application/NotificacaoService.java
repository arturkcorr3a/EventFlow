package br.pucrs.eventflow.emissao.application;

import br.pucrs.eventflow.emissao.domain.Notificacao;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Registers the receipt e-mail of an issued order (US-36, design D1): the consumed message and a
 * pending notification, in one transaction. The e-mail itself is sent by a worker.
 */
@Service
public class NotificacaoService {

  /** The topic of ticket.issued, the origin recorded in {@code evento_processado}. */
  public static final String ORIGEM = "emissao.ingressos";

  private static final Logger LOG = LoggerFactory.getLogger(NotificacaoService.class);

  private final EventoProcessadoRepository processados;
  private final NotificacaoRepository notificacoes;
  private final Clock clock;

  /** Creates the use case over the consumed messages, the notifications and the clock. */
  public NotificacaoService(
      EventoProcessadoRepository processados, NotificacaoRepository notificacoes, Clock clock) {
    this.processados = processados;
    this.notificacoes = notificacoes;
    this.clock = clock;
  }

  /**
   * Registers the pending e-mail receipt of the order, sent to {@code clienteEmail}. A message
   * already processed, or an order that already has a receipt, has no effect.
   *
   * @return whether a notification was registered
   */
  @Transactional
  public boolean registrar(UUID pedidoId, String clienteEmail, String eventId) {
    Instant agora = clock.instant();
    if (!processados.registrar(EmissaoIngressosService.CONSUMIDOR, eventId, ORIGEM, agora)) {
      LOG.info("Message {} already processed, skipped", eventId);
      return false;
    }
    boolean registrada =
        notificacoes.registrar(
            Notificacao.pendente(UUID.randomUUID(), pedidoId, clienteEmail, agora));
    if (registrada) {
      LOG.info("Receipt of order {} registered", pedidoId);
    } else {
      LOG.info("Order {} already has a receipt, message {} skipped", pedidoId, eventId);
    }
    return registrada;
  }
}
