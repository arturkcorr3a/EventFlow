package br.pucrs.eventflow.telemetria.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class NavegacaoDomainTest {

  private static final UUID EVENTO_ID = UUID.randomUUID();
  private static final UUID SETOR_ID = UUID.randomUUID();
  private static final Instant NOW = Instant.parse("2026-12-01T15:00:00Z");

  @Test
  void acceptsValidBatchAndTrimsSessionId() {
    ItemNavegacao view = new ItemNavegacao(EVENTO_ID, TipoNavegacao.VISUALIZACAO_EVENTO, null, NOW);
    ItemNavegacao seat = new ItemNavegacao(EVENTO_ID, TipoNavegacao.SELECAO_ASSENTO, SETOR_ID, NOW);
    LoteNavegacao batch = new LoteNavegacao("  sess-1  ", null, List.of(view, seat));

    assertThat(batch.sessaoId()).isEqualTo("sess-1");
    assertThat(batch.clienteId()).isNull();
    assertThat(batch.itens()).containsExactly(view, seat);
  }

  @Test
  void rejectsInvalidItemNavegacao() {
    assertThatThrownBy(() -> new ItemNavegacao(null, TipoNavegacao.VISUALIZACAO_EVENTO, null, NOW))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemNavegacao(EVENTO_ID, null, null, NOW))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new ItemNavegacao(EVENTO_ID, TipoNavegacao.SELECAO_ASSENTO, null, NOW))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(
            () -> new ItemNavegacao(EVENTO_ID, TipoNavegacao.INICIO_CHECKOUT, null, null))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }

  @Test
  void rejectsInvalidLoteNavegacao() {
    ItemNavegacao item = new ItemNavegacao(EVENTO_ID, TipoNavegacao.VISUALIZACAO_EVENTO, null, NOW);
    assertThatThrownBy(() -> new LoteNavegacao(" ", null, List.of(item)))
        .isInstanceOf(TelemetriaInvalidaException.class);
    String tooLong = "x".repeat(LoteNavegacao.MAX_SESSAO_ID_LENGTH + 1);
    assertThatThrownBy(() -> new LoteNavegacao(tooLong, null, List.of(item)))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new LoteNavegacao("sess-1", null, List.of()))
        .isInstanceOf(TelemetriaInvalidaException.class);
    List<ItemNavegacao> tooMany = new ArrayList<>();
    for (int i = 0; i <= LoteNavegacao.MAX_BATCH_SIZE; i++) {
      tooMany.add(item);
    }
    assertThatThrownBy(() -> new LoteNavegacao("sess-1", null, tooMany))
        .isInstanceOf(TelemetriaInvalidaException.class);
    List<ItemNavegacao> withNull = new ArrayList<>();
    withNull.add(null);
    assertThatThrownBy(() -> new LoteNavegacao("sess-1", null, withNull))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }

  @Test
  void validatesEventoNavegacao() {
    UUID id = UUID.randomUUID();
    EventoNavegacao valid =
        new EventoNavegacao(
            id, EVENTO_ID, " sess-2 ", null, TipoNavegacao.SELECAO_ASSENTO, SETOR_ID, NOW);
    assertThat(valid.sessaoId()).isEqualTo("sess-2");

    assertThatThrownBy(
            () ->
                new EventoNavegacao(
                    null, EVENTO_ID, "sess", null, TipoNavegacao.VISUALIZACAO_EVENTO, null, NOW))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(
            () ->
                new EventoNavegacao(
                    id, null, "sess", null, TipoNavegacao.VISUALIZACAO_EVENTO, null, NOW))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(
            () ->
                new EventoNavegacao(
                    id, EVENTO_ID, "", null, TipoNavegacao.VISUALIZACAO_EVENTO, null, NOW))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(
            () ->
                new EventoNavegacao(
                    id,
                    EVENTO_ID,
                    "a".repeat(LoteNavegacao.MAX_SESSAO_ID_LENGTH + 1),
                    null,
                    TipoNavegacao.VISUALIZACAO_EVENTO,
                    null,
                    NOW))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(() -> new EventoNavegacao(id, EVENTO_ID, "sess", null, null, null, NOW))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(
            () ->
                new EventoNavegacao(
                    id, EVENTO_ID, "sess", null, TipoNavegacao.SELECAO_ASSENTO, null, NOW))
        .isInstanceOf(TelemetriaInvalidaException.class);
    assertThatThrownBy(
            () ->
                new EventoNavegacao(
                    id, EVENTO_ID, "sess", null, TipoNavegacao.VISUALIZACAO_EVENTO, null, null))
        .isInstanceOf(TelemetriaInvalidaException.class);
  }
}
