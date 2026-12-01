package br.pucrs.eventflow.emissao.application;

import br.pucrs.eventflow.emissao.domain.CodigoIngresso;
import br.pucrs.eventflow.emissao.domain.DadosIngresso;
import br.pucrs.eventflow.emissao.domain.DocumentoIngresso;
import br.pucrs.eventflow.emissao.domain.Ingresso;
import br.pucrs.eventflow.emissao.domain.ItemPedidoPago;
import br.pucrs.eventflow.emissao.domain.PedidoPago;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues the tickets of a paid order (US-34): one {@code INGRESSO} per item, with the document of
 * US-35, and {@code ticket.issued} in the outbox, all in one transaction with the record of the
 * consumed message (design D1).
 */
@Service
public class EmissaoIngressosService {

  /** The consumer name in {@code evento_processado}: the consumer group of the service. */
  public static final String CONSUMIDOR = "emissao";

  /** Event type published when the tickets of an order are issued. */
  public static final String TICKET_ISSUED = "ticket.issued";

  /** Aggregate type of {@code ticket.issued} in the outbox; the publisher maps it to its topic. */
  public static final String AGREGADO_TIPO = "PEDIDO";

  private static final Logger LOG = LoggerFactory.getLogger(EmissaoIngressosService.class);

  private final EventoProcessadoRepository processados;
  private final IngressoRepository ingressos;
  private final DocumentoIngressoService documentos;
  private final OutboxRepository outbox;
  private final Clock clock;
  private final RandomGenerator random;

  /** Creates the use case over the storage, the ticket document, the outbox and the clock. */
  @Autowired
  public EmissaoIngressosService(
      EventoProcessadoRepository processados,
      IngressoRepository ingressos,
      DocumentoIngressoService documentos,
      OutboxRepository outbox,
      Clock clock) {
    this(processados, ingressos, documentos, outbox, clock, new SecureRandom());
  }

  EmissaoIngressosService(
      EventoProcessadoRepository processados,
      IngressoRepository ingressos,
      DocumentoIngressoService documentos,
      OutboxRepository outbox,
      Clock clock,
      RandomGenerator random) {
    this.processados = processados;
    this.ingressos = ingressos;
    this.documentos = documentos;
    this.outbox = outbox;
    this.clock = clock;
    this.random = random;
  }

  /**
   * Issues the tickets of {@code pedido}, carried by the message {@code eventId} of {@code origem}.
   * A message already processed, or an order that already has tickets, has no effect.
   *
   * @return whether tickets were issued
   * @throws AssentoJaEmitidoException when a seat already has a ticket; nothing is written
   */
  @Transactional
  public boolean emitir(PedidoPago pedido, String eventId, String origem) {
    Instant agora = clock.instant();
    if (!processados.registrar(CONSUMIDOR, eventId, origem, agora)) {
      LOG.info("Message {} already processed, skipped", eventId);
      return false;
    }
    if (ingressos.existeParaPedido(pedido.pedidoId())) {
      LOG.info("Order {} already has tickets, message {} skipped", pedido.pedidoId(), eventId);
      return false;
    }
    // One instant for the whole order: the time stamp of every ticket and of ticket.issued.
    Instant emitidoEm = agora.truncatedTo(ChronoUnit.SECONDS);
    List<Ingresso> emitidos = new ArrayList<>(pedido.itens().size());
    for (ItemPedidoPago item : pedido.itens()) {
      DadosIngresso dados =
          pedido.dadosIngresso(item, UUID.randomUUID(), CodigoIngresso.gerar(random), emitidoEm);
      DocumentoIngresso documento = documentos.gerar(dados);
      Ingresso ingresso = Ingresso.emitido(pedido, item, dados, documento);
      ingressos.inserir(ingresso);
      emitidos.add(ingresso);
    }
    outbox.registrar(
        new NovaMensagem(
            AGREGADO_TIPO, pedido.pedidoId(), TICKET_ISSUED, payload(pedido, emitidos, emitidoEm)),
        agora);
    LOG.info("Issued {} tickets of order {}", emitidos.size(), pedido.pedidoId());
    return true;
  }

  /** The payload of ticket.issued (docs/estrutura-mensageria-kafka.md, section 5.5). */
  static Map<String, Object> payload(
      PedidoPago pedido, List<Ingresso> emitidos, Instant emitidoEm) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("pedidoId", pedido.pedidoId().toString());
    payload.put("eventoId", pedido.eventoId().toString());
    payload.put("clienteId", pedido.clienteId().toString());
    payload.put("clienteNome", pedido.clienteNome());
    payload.put("clienteEmail", pedido.clienteEmail());
    payload.put("valorTotal", pedido.valorTotal());
    payload.put("emitidoEm", emitidoEm.toString());
    List<Map<String, Object>> itens = new ArrayList<>(emitidos.size());
    for (Ingresso ingresso : emitidos) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("ingressoId", ingresso.id().toString());
      item.put("itemPedidoId", ingresso.itemPedidoId().toString());
      item.put("setorId", ingresso.setorId().toString());
      item.put("assentoId", ingresso.assentoId() == null ? null : ingresso.assentoId().toString());
      item.put("codigo", ingresso.codigo());
      item.put("precoUnitario", ingresso.precoUnitario());
      itens.add(item);
    }
    payload.put("ingressos", itens);
    return payload;
  }
}
