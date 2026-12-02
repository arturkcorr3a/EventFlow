package br.pucrs.eventflow.emissao.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Requirement "Retentativa sem afetar a compra" of the notificacao-comprovante spec (US-36). */
class NotificacaoTest {

  static final Instant AGORA = Instant.parse("2026-12-01T15:30:00Z");

  static Notificacao nova() {
    return Notificacao.pendente(UUID.randomUUID(), UUID.randomUUID(), "maria@example.com", AGORA);
  }

  @Test
  void newNotificationIsPendingAndDueAtOnce() {
    Notificacao notificacao = nova();

    assertThat(notificacao.estado()).isEqualTo(EstadoNotificacao.PENDENTE);
    assertThat(notificacao.canal()).isEqualTo(CanalNotificacao.EMAIL);
    assertThat(notificacao.tentativas()).isZero();
    assertThat(notificacao.proximaTentativaEm()).isEqualTo(AGORA);
    assertThat(notificacao.enviadaEm()).isNull();
  }

  @Test
  void sentNotification() {
    Instant envio = AGORA.plusSeconds(3);

    Notificacao enviada = nova().registrarEnvio(envio);

    assertThat(enviada.estado()).isEqualTo(EstadoNotificacao.ENVIADA);
    assertThat(enviada.tentativas()).isEqualTo(1);
    assertThat(enviada.enviadaEm()).isEqualTo(envio);
  }

  @Test
  void failuresWaitOneTwoFourAndEightMinutesAndThenGiveUp() {
    Notificacao notificacao = nova();
    Instant agora = AGORA;
    for (int minutos : new int[] {1, 2, 4, 8}) {
      notificacao =
          notificacao.registrarFalha("connection refused", agora, PoliticaRetentativa.PADRAO);
      assertThat(notificacao.estado()).isEqualTo(EstadoNotificacao.PENDENTE);
      assertThat(notificacao.proximaTentativaEm())
          .isEqualTo(agora.plus(Duration.ofMinutes(minutos)));
      agora = notificacao.proximaTentativaEm();
    }

    Notificacao falha = notificacao.registrarFalha("timeout", agora, PoliticaRetentativa.PADRAO);

    assertThat(falha.estado()).isEqualTo(EstadoNotificacao.FALHA);
    assertThat(falha.tentativas()).isEqualTo(5);
    assertThat(falha.ultimoErro()).isEqualTo("timeout");
  }

  @Test
  void sentAfterFailureCountsBothAttempts() {
    Notificacao enviada =
        nova()
            .registrarFalha("connection refused", AGORA, PoliticaRetentativa.PADRAO)
            .registrarEnvio(AGORA.plusSeconds(60));

    assertThat(enviada.estado()).isEqualTo(EstadoNotificacao.ENVIADA);
    assertThat(enviada.tentativas()).isEqualTo(2);
    assertThat(enviada.ultimoErro()).isEqualTo("connection refused");
  }

  @Test
  void longOrMissingErrorIsKeptShort() {
    Notificacao longa = nova().registrarFalha("x".repeat(5000), AGORA, PoliticaRetentativa.PADRAO);
    Notificacao vazia = nova().registrarFalha(null, AGORA, PoliticaRetentativa.PADRAO);

    assertThat(longa.ultimoErro()).hasSize(Notificacao.MAX_ERRO);
    assertThat(vazia.ultimoErro()).isEqualTo("unknown error");
  }

  @Test
  void sentOrFailedNotificationDoesNotChangeAnymore() {
    Notificacao enviada = nova().registrarEnvio(AGORA);
    Notificacao falha =
        nova().registrarFalha("x", AGORA, new PoliticaRetentativa(1, Duration.ofSeconds(1)));

    assertThat(falha.estado()).isEqualTo(EstadoNotificacao.FALHA);
    assertThatThrownBy(() -> enviada.registrarEnvio(AGORA))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> falha.registrarFalha("y", AGORA, PoliticaRetentativa.PADRAO))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void policyNeedsAttemptsAndPositiveWait() {
    assertThatThrownBy(() -> new PoliticaRetentativa(0, Duration.ofSeconds(1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new PoliticaRetentativa(3, Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> PoliticaRetentativa.PADRAO.esperaApos(0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
