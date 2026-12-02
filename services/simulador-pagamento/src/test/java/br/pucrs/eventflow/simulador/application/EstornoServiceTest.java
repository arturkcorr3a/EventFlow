package br.pucrs.eventflow.simulador.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.simulador.application.IdempotencyKeyException.Reason;
import br.pucrs.eventflow.simulador.domain.CartoesTeste;
import br.pucrs.eventflow.simulador.domain.Cenario;
import br.pucrs.eventflow.simulador.domain.Cobranca;
import br.pucrs.eventflow.simulador.domain.CobrancaNaoEstornavelException;
import br.pucrs.eventflow.simulador.domain.DadosCobranca;
import br.pucrs.eventflow.simulador.domain.EstadoCobranca;
import br.pucrs.eventflow.simulador.persistence.InMemoryCobrancaRepository;
import br.pucrs.eventflow.simulador.persistence.InMemoryIdempotencyStore;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Refund of charges under an idempotency key (US-30, design D3). */
class EstornoServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-02T12:00:00Z");

  private final InMemoryCobrancaRepository cobrancas = new InMemoryCobrancaRepository();
  private final EstornoService service =
      new EstornoService(
          cobrancas, new InMemoryIdempotencyStore<>(), Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  void approvedChargeIsRefunded() {
    Cobranca cobranca = concluida(Cenario.APROVADO);

    EstornoService.Resultado resultado = service.estornar("k", cobranca.transacaoId());

    assertThat(resultado.replayed()).isFalse();
    assertThat(resultado.estorno())
        .isEqualTo(new EstornoConcluido(cobranca.transacaoId(), EstadoCobranca.ESTORNADO, NOW));
    assertThat(cobranca.estado()).isEqualTo(EstadoCobranca.ESTORNADO);
  }

  @Test
  void repetitionReplaysTheAnswer() {
    Cobranca cobranca = concluida(Cenario.APROVADO);
    EstornoConcluido first = service.estornar("k", cobranca.transacaoId()).estorno();

    EstornoService.Resultado second = service.estornar("k", cobranca.transacaoId());

    assertThat(second.replayed()).isTrue();
    assertThat(second.estorno()).isEqualTo(first);
  }

  @Test
  void sameKeyForAnotherChargeIsReused() {
    service.estornar("k", concluida(Cenario.APROVADO).transacaoId());
    UUID outra = concluida(Cenario.APROVADO).transacaoId();

    assertThatThrownBy(() -> service.estornar("k", outra))
        .isInstanceOfSatisfying(
            IdempotencyKeyException.class, e -> assertThat(e.reason()).isEqualTo(Reason.REUSED));
  }

  @Test
  void failureReleasesTheKey() {
    Cobranca recusada = concluida(Cenario.RECUSADO_CARTAO);

    assertThatThrownBy(() -> service.estornar("k", recusada.transacaoId()))
        .isInstanceOf(CobrancaNaoEstornavelException.class);
    assertThatThrownBy(() -> service.estornar("k", UUID.randomUUID()))
        .isInstanceOf(CobrancaNaoEncontradaException.class);
  }

  @Test
  void missingKeyIsRejected() {
    assertThatThrownBy(() -> service.estornar(" ", UUID.randomUUID()))
        .isInstanceOfSatisfying(
            IdempotencyKeyException.class, e -> assertThat(e.reason()).isEqualTo(Reason.MISSING));
  }

  private Cobranca concluida(Cenario cenario) {
    Cobranca cobranca =
        Cobranca.criar(
            UUID.randomUUID(),
            UUID.randomUUID(),
            DadosCobranca.validar(
                "pag-1", BigDecimal.TEN, CartoesTeste.APROVADO, "http://checkout.test/hook"),
            cenario,
            NOW);
    cobranca.concluir(NOW);
    cobrancas.save(cobranca);
    return cobranca;
  }
}
