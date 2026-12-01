package br.pucrs.eventflow.emissao.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.emissao.domain.CodigoIngresso;
import br.pucrs.eventflow.emissao.domain.DadosIngresso;
import br.pucrs.eventflow.emissao.domain.DocumentoIngresso;
import br.pucrs.eventflow.emissao.domain.EstadoIngresso;
import br.pucrs.eventflow.emissao.domain.Ingresso;
import br.pucrs.eventflow.emissao.domain.ItemPedidoPago;
import br.pucrs.eventflow.emissao.domain.PedidoPago;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Requirements of the emissao-ingressos spec that do not need Kafka (US-34, design D1 and D3). */
class EmissaoIngressosServiceTest {

  static final Instant AGORA = Instant.parse("2026-12-01T15:30:05.123456Z");
  static final Instant EMITIDO = Instant.parse("2026-12-01T15:30:05Z");
  static final String ORIGEM = "checkout.pedidos";

  private final EventoProcessadoRepository processados = mock(EventoProcessadoRepository.class);
  private final IngressoRepository ingressos = mock(IngressoRepository.class);
  private final DocumentoIngressoService documentos = mock(DocumentoIngressoService.class);
  private final OutboxRepository outbox = mock(OutboxRepository.class);
  private final EmissaoIngressosService service =
      new EmissaoIngressosService(
          processados,
          ingressos,
          documentos,
          outbox,
          Clock.fixed(AGORA, ZoneOffset.UTC),
          new Random(7));

  private final ItemPedidoPago numerado =
      new ItemPedidoPago(
          UUID.randomUUID(),
          UUID.randomUUID(),
          "Cadeira Inferior",
          UUID.randomUUID(),
          "Fila C, 12",
          new BigDecimal("250.00"));
  private final ItemPedidoPago pista =
      new ItemPedidoPago(
          UUID.randomUUID(), UUID.randomUUID(), "Pista", null, null, new BigDecimal("90"));
  private final PedidoPago pedido =
      new PedidoPago(
          UUID.randomUUID(),
          UUID.randomUUID(),
          "Festival de Verão",
          Instant.parse("2027-01-15T22:00:00Z"),
          "Arena Porto Alegre",
          UUID.randomUUID(),
          "Maria Silva",
          "maria@example.com",
          new BigDecimal("340.00"),
          List.of(numerado, pista));

  @BeforeEach
  void newMessageOfNewOrder() {
    when(processados.registrar("emissao", "event-1", ORIGEM, AGORA)).thenReturn(true);
    when(ingressos.existeParaPedido(pedido.pedidoId())).thenReturn(false);
    when(documentos.gerar(any()))
        .thenAnswer(
            call -> {
              DadosIngresso dados = call.getArgument(0);
              return new DocumentoIngresso(
                  "token-" + dados.ingressoId(), DocumentoIngresso.pdfRefDe(dados.ingressoId()));
            });
  }

  @Test
  void orderWithSeatAndStandingPlaceIssuesOneTicketPerItem() {
    assertThat(service.emitir(pedido, "event-1", ORIGEM)).isTrue();

    List<Ingresso> emitidos = inserted(2);
    assertThat(emitidos)
        .extracting(Ingresso::itemPedidoId)
        .containsExactly(numerado.itemPedidoId(), pista.itemPedidoId());
    assertThat(emitidos.get(0).assentoId()).isEqualTo(numerado.assentoId());
    assertThat(emitidos.get(0).assentoRotulo()).isEqualTo("Fila C, 12");
    assertThat(emitidos.get(1).assentoId()).isNull();
    assertThat(emitidos.get(0).precoUnitario()).isEqualTo(new BigDecimal("250.00"));
    assertThat(emitidos.get(1).precoUnitario()).isEqualTo(new BigDecimal("90.00"));
    assertThat(emitidos)
        .allSatisfy(
            ingresso -> {
              assertThat(ingresso.estado()).isEqualTo(EstadoIngresso.EMITIDO);
              assertThat(ingresso.pedidoId()).isEqualTo(pedido.pedidoId());
              assertThat(ingresso.titularNome()).isEqualTo("Maria Silva");
              assertThat(CodigoIngresso.isValido(ingresso.codigo())).isTrue();
              assertThat(ingresso.qrToken()).isEqualTo("token-" + ingresso.id());
              assertThat(ingresso.pdfRef()).isEqualTo(ingresso.id() + ".pdf");
            });
    assertThat(emitidos.get(0).codigo()).isNotEqualTo(emitidos.get(1).codigo());
  }

  @Test
  void wholeOrderHasTheSameInstantOfIssueInWholeSeconds() {
    service.emitir(pedido, "event-1", ORIGEM);

    assertThat(inserted(2)).extracting(Ingresso::emitidoEm).containsOnly(EMITIDO);
  }

  @Test
  void ticketIssuedGoesToTheOutboxWithThePayloadOfTheContract() {
    service.emitir(pedido, "event-1", ORIGEM);

    List<Ingresso> emitidos = inserted(2);
    ArgumentCaptor<NovaMensagem> mensagem = ArgumentCaptor.forClass(NovaMensagem.class);
    verify(outbox).registrar(mensagem.capture(), any());
    assertThat(mensagem.getValue().agregadoTipo()).isEqualTo("PEDIDO");
    assertThat(mensagem.getValue().agregadoId()).isEqualTo(pedido.pedidoId());
    assertThat(mensagem.getValue().tipoEvento()).isEqualTo("ticket.issued");
    Map<String, Object> payload = mensagem.getValue().payload();
    assertThat(payload)
        .containsEntry("pedidoId", pedido.pedidoId().toString())
        .containsEntry("eventoId", pedido.eventoId().toString())
        .containsEntry("clienteId", pedido.clienteId().toString())
        .containsEntry("clienteNome", "Maria Silva")
        .containsEntry("clienteEmail", "maria@example.com")
        .containsEntry("valorTotal", new BigDecimal("340.00"))
        .containsEntry("emitidoEm", "2026-12-01T15:30:05Z");
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> itens = (List<Map<String, Object>>) payload.get("ingressos");
    assertThat(itens).hasSize(2);
    assertThat(itens.get(0))
        .containsEntry("ingressoId", emitidos.get(0).id().toString())
        .containsEntry("itemPedidoId", numerado.itemPedidoId().toString())
        .containsEntry("setorId", numerado.setorId().toString())
        .containsEntry("assentoId", numerado.assentoId().toString())
        .containsEntry("codigo", emitidos.get(0).codigo())
        .containsEntry("precoUnitario", new BigDecimal("250.00"));
    assertThat(itens.get(1))
        .containsEntry("assentoId", null)
        .containsEntry("precoUnitario", new BigDecimal("90.00"));
  }

  @Test
  void messageAlreadyProcessedHasNoEffect() {
    when(processados.registrar("emissao", "event-1", ORIGEM, AGORA)).thenReturn(false);

    assertThat(service.emitir(pedido, "event-1", ORIGEM)).isFalse();

    verifyNoInteractions(ingressos, documentos, outbox);
  }

  @Test
  void orderAlreadyIssuedHasNoEffect() {
    when(ingressos.existeParaPedido(pedido.pedidoId())).thenReturn(true);

    assertThat(service.emitir(pedido, "event-1", ORIGEM)).isFalse();

    verify(ingressos, never()).inserir(any());
    verifyNoInteractions(documentos, outbox);
  }

  @Test
  void seatAlreadyIssuedStopsTheOrderBeforeTheOutbox() {
    doThrow(new AssentoJaEmitidoException("seat taken", null)).when(ingressos).inserir(any());

    assertThatThrownBy(() -> service.emitir(pedido, "event-1", ORIGEM))
        .isInstanceOf(AssentoJaEmitidoException.class);

    verify(outbox, never()).registrar(any(), any());
  }

  private List<Ingresso> inserted(int count) {
    ArgumentCaptor<Ingresso> captor = ArgumentCaptor.forClass(Ingresso.class);
    verify(ingressos, times(count)).inserir(captor.capture());
    return captor.getAllValues();
  }
}
