package br.pucrs.eventflow.emissao.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.emissao.domain.CanalNotificacao;
import br.pucrs.eventflow.emissao.domain.EstadoNotificacao;
import br.pucrs.eventflow.emissao.domain.Notificacao;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Requirements "Notificação registrada" and "Um e-mail por pedido" (US-36, design D1). */
class NotificacaoServiceTest {

  static final Instant AGORA = Instant.parse("2026-12-01T15:30:05Z");
  static final UUID PEDIDO = UUID.randomUUID();

  private final EventoProcessadoRepository processados = mock(EventoProcessadoRepository.class);
  private final NotificacaoRepository notificacoes = mock(NotificacaoRepository.class);
  private final NotificacaoService service =
      new NotificacaoService(processados, notificacoes, Clock.fixed(AGORA, ZoneOffset.UTC));

  @Test
  void issuedOrderGetsPendingEmailReceipt() {
    when(processados.registrar("emissao", "event-1", "emissao.ingressos", AGORA)).thenReturn(true);
    when(notificacoes.registrar(any())).thenReturn(true);

    assertThat(service.registrar(PEDIDO, "maria@example.com", "event-1")).isTrue();

    ArgumentCaptor<Notificacao> notificacao = ArgumentCaptor.forClass(Notificacao.class);
    verify(notificacoes).registrar(notificacao.capture());
    assertThat(notificacao.getValue().pedidoId()).isEqualTo(PEDIDO);
    assertThat(notificacao.getValue().canal()).isEqualTo(CanalNotificacao.EMAIL);
    assertThat(notificacao.getValue().destinatario()).isEqualTo("maria@example.com");
    assertThat(notificacao.getValue().estado()).isEqualTo(EstadoNotificacao.PENDENTE);
    assertThat(notificacao.getValue().tentativas()).isZero();
    assertThat(notificacao.getValue().proximaTentativaEm()).isEqualTo(AGORA);
  }

  @Test
  void messageAlreadyProcessedHasNoEffect() {
    when(processados.registrar("emissao", "event-1", "emissao.ingressos", AGORA)).thenReturn(false);

    assertThat(service.registrar(PEDIDO, "maria@example.com", "event-1")).isFalse();

    verifyNoInteractions(notificacoes);
  }

  @Test
  void orderWithReceiptHasNoNewOne() {
    when(processados.registrar("emissao", "event-2", "emissao.ingressos", AGORA)).thenReturn(true);
    when(notificacoes.registrar(any())).thenReturn(false);

    assertThat(service.registrar(PEDIDO, "maria@example.com", "event-2")).isFalse();
  }
}
