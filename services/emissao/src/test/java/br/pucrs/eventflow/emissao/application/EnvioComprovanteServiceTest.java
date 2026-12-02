package br.pucrs.eventflow.emissao.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.emissao.domain.EstadoIngresso;
import br.pucrs.eventflow.emissao.domain.EstadoNotificacao;
import br.pucrs.eventflow.emissao.domain.Ingresso;
import br.pucrs.eventflow.emissao.domain.Notificacao;
import br.pucrs.eventflow.emissao.domain.PoliticaRetentativa;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Sending of the receipt by the worker (US-36, design D4). */
class EnvioComprovanteServiceTest {

  static final Instant AGORA = Instant.parse("2026-12-01T15:30:05Z");
  static final UUID PEDIDO = UUID.randomUUID();

  private final NotificacaoRepository notificacoes = mock(NotificacaoRepository.class);
  private final IngressoRepository ingressos = mock(IngressoRepository.class);
  private final PdfStorage pdfs = mock(PdfStorage.class);
  private final EmailSender email = mock(EmailSender.class);
  private final EnvioComprovanteService service =
      new EnvioComprovanteService(
          notificacoes,
          ingressos,
          pdfs,
          email,
          Clock.fixed(AGORA, ZoneOffset.UTC),
          new PoliticaRetentativa(2, Duration.ofMinutes(1)));

  private final Notificacao pendente =
      Notificacao.pendente(UUID.randomUUID(), PEDIDO, "maria@example.com", AGORA);

  static Ingresso ingresso(String codigo, String assento, String preco) {
    return new Ingresso(
        UUID.randomUUID(),
        PEDIDO,
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        assento == null ? null : UUID.randomUUID(),
        UUID.randomUUID(),
        codigo,
        "Festival de Verão",
        Instant.parse("2027-01-15T22:00:00Z"),
        "Arena Porto Alegre",
        "Cadeira Inferior",
        assento,
        "Maria Silva",
        new BigDecimal(preco),
        "token",
        codigo + ".pdf",
        EstadoIngresso.EMITIDO,
        AGORA);
  }

  @Test
  void pendingReceiptIsSentWithOnePdfPerTicket() {
    when(notificacoes.travarProximaVencida(AGORA)).thenReturn(Optional.of(pendente));
    when(ingressos.listarPorPedido(PEDIDO))
        .thenReturn(
            List.of(
                ingresso("7K3M-Q9TB-2XHR", "Fila C, assento 12", "250.00"),
                ingresso("2XHR-7K3M-Q9TB", null, "90.00")));
    when(pdfs.read("7K3M-Q9TB-2XHR.pdf")).thenReturn(new byte[] {1});
    when(pdfs.read("2XHR-7K3M-Q9TB.pdf")).thenReturn(new byte[] {2});

    assertThat(service.enviarProxima()).isTrue();

    ArgumentCaptor<EmailSender.Email> enviado = ArgumentCaptor.forClass(EmailSender.Email.class);
    verify(email).enviar(enviado.capture());
    assertThat(enviado.getValue().destinatario()).isEqualTo("maria@example.com");
    assertThat(enviado.getValue().assunto()).isEqualTo("Seus ingressos para Festival de Verão");
    assertThat(enviado.getValue().texto()).contains("R$ 340,00");
    assertThat(enviado.getValue().anexos())
        .extracting(EmailSender.Anexo::nome)
        .containsExactly("ingresso-7K3M-Q9TB-2XHR.pdf", "ingresso-2XHR-7K3M-Q9TB.pdf");
    assertThat(enviado.getValue().anexos().get(1).conteudo()).containsExactly(2);
    Notificacao atualizada = updated();
    assertThat(atualizada.estado()).isEqualTo(EstadoNotificacao.ENVIADA);
    assertThat(atualizada.tentativas()).isEqualTo(1);
    assertThat(atualizada.enviadaEm()).isEqualTo(AGORA);
  }

  @Test
  void serverFailureIsRecordedAndRetriedLater() {
    when(notificacoes.travarProximaVencida(AGORA)).thenReturn(Optional.of(pendente));
    when(ingressos.listarPorPedido(PEDIDO))
        .thenReturn(List.of(ingresso("7K3M-Q9TB-2XHR", null, "10")));
    when(pdfs.read(any())).thenReturn(new byte[] {1});
    doThrow(new IllegalStateException("connection refused")).when(email).enviar(any());

    assertThat(service.enviarProxima()).isTrue();

    Notificacao atualizada = updated();
    assertThat(atualizada.estado()).isEqualTo(EstadoNotificacao.PENDENTE);
    assertThat(atualizada.tentativas()).isEqualTo(1);
    assertThat(atualizada.ultimoErro()).contains("connection refused");
    assertThat(atualizada.proximaTentativaEm()).isEqualTo(AGORA.plus(Duration.ofMinutes(1)));
  }

  @Test
  void lastAttemptThatFailsGivesUp() {
    Notificacao segunda =
        pendente.registrarFalha("x", AGORA, new PoliticaRetentativa(2, Duration.ofMinutes(1)));
    when(notificacoes.travarProximaVencida(AGORA)).thenReturn(Optional.of(segunda));
    when(ingressos.listarPorPedido(PEDIDO))
        .thenReturn(List.of(ingresso("7K3M-Q9TB-2XHR", null, "10")));
    when(pdfs.read(any())).thenReturn(new byte[] {1});
    doThrow(new IllegalStateException("timeout")).when(email).enviar(any());

    service.enviarProxima();

    assertThat(updated().estado()).isEqualTo(EstadoNotificacao.FALHA);
  }

  @Test
  void orderWithoutTicketsCountsAsFailedAttempt() {
    when(notificacoes.travarProximaVencida(AGORA)).thenReturn(Optional.of(pendente));
    when(ingressos.listarPorPedido(PEDIDO)).thenReturn(List.of());

    assertThat(service.enviarProxima()).isTrue();

    verify(email, never()).enviar(any());
    assertThat(updated().ultimoErro()).contains("has no tickets");
  }

  @Test
  void nothingDueSendsNothing() {
    when(notificacoes.travarProximaVencida(AGORA)).thenReturn(Optional.empty());

    assertThat(service.enviarProxima()).isFalse();

    verifyNoInteractions(email, ingressos, pdfs);
  }

  private Notificacao updated() {
    ArgumentCaptor<Notificacao> captor = ArgumentCaptor.forClass(Notificacao.class);
    verify(notificacoes).atualizar(captor.capture());
    return captor.getValue();
  }
}
