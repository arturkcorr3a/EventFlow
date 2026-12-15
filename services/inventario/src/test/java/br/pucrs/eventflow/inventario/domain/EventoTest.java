package br.pucrs.eventflow.inventario.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class EventoTest {

  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  private static final UUID OWNER = UUID.randomUUID();
  private static final Composicao COMPLETE =
      new Composicao(List.of(new SetorResumo(UUID.randomUUID(), "Pista", "PISTA", 100)), true);

  private static DadosEvento dados() {
    return new DadosEvento(
        "Show",
        "Descricao",
        "MUSICA",
        NOW.plusSeconds(86_400),
        "Arena",
        "Porto Alegre",
        NOW.minusSeconds(3_600));
  }

  private static Evento rascunho() {
    return Evento.criar(OWNER, dados(), NOW);
  }

  private static Evento com(EstadoEvento estado) {
    Evento e = rascunho();
    return new Evento(e.id(), OWNER, e.dados(), "/img.png", estado, NOW);
  }

  @Test
  void newEventIsDraftWithoutImage() {
    Evento e = rascunho();

    assertThat(e.estado()).isEqualTo(EstadoEvento.RASCUNHO);
    assertThat(e.imagemUrl()).isNull();
    assertThat(e.organizadorUsuarioId()).isEqualTo(OWNER);
    assertThat(e.id()).isNotNull();
  }

  @Test
  void blankNameAndTooLongFieldsAreReportedTogether() {
    DadosEvento d = new DadosEvento(" ", "x".repeat(4001), "M", NOW.plusSeconds(10), "L", "C", NOW);

    assertThatThrownBy(() -> Evento.criar(OWNER, d, NOW))
        .isInstanceOfSatisfying(
            EventoInvalidoException.class,
            ex -> assertThat(ex.campos()).containsExactly("nome", "descricao"));
  }

  @Test
  void nameOver150CharactersIsInvalid() {
    DadosEvento d = new DadosEvento("n".repeat(151), "d", "c", NOW.plusSeconds(10), "l", "c", NOW);

    assertThatThrownBy(() -> Evento.criar(OWNER, d, NOW))
        .isInstanceOfSatisfying(
            EventoInvalidoException.class, ex -> assertThat(ex.campos()).containsExactly("nome"));
  }

  @Test
  void salesOpeningAfterTheEventIsInvalid() {
    DadosEvento d =
        new DadosEvento("n", "d", "c", NOW.plusSeconds(10), "l", "c", NOW.plusSeconds(20));

    assertThatThrownBy(() -> Evento.criar(OWNER, d, NOW))
        .isInstanceOfSatisfying(
            EventoInvalidoException.class,
            ex -> assertThat(ex.campos()).containsExactly("aberturaVendasEm"));
  }

  @Test
  void missingDatesAreInvalid() {
    DadosEvento d = new DadosEvento("n", "d", "c", null, "l", "c", null);

    assertThatThrownBy(() -> Evento.criar(OWNER, d, NOW))
        .isInstanceOfSatisfying(
            EventoInvalidoException.class,
            ex -> assertThat(ex.campos()).containsExactly("dataHora", "aberturaVendasEm"));
  }

  @Test
  void draftCanBeEditedAndKeepsIdentity() {
    Evento e = rascunho();
    DadosEvento novos =
        new DadosEvento("Novo", "d", "c", NOW.plusSeconds(500), "l", "c", NOW.plusSeconds(100));

    Evento editado = e.alterar(novos);

    assertThat(editado.dados().nome()).isEqualTo("Novo");
    assertThat(editado.id()).isEqualTo(e.id());
    assertThat(editado.estado()).isEqualTo(EstadoEvento.RASCUNHO);
  }

  @Test
  void editingValidatesAgain() {
    Evento e = rascunho();
    DadosEvento invalido = new DadosEvento("", "d", "c", NOW.plusSeconds(500), "l", "c", NOW);

    assertThatThrownBy(() -> e.alterar(invalido)).isInstanceOf(EventoInvalidoException.class);
  }

  @ParameterizedTest
  @MethodSource("nonDraftStates")
  void onlyDraftsCanBeEditedOrGetAnImage(EstadoEvento estado) {
    Evento e = com(estado);

    assertThatThrownBy(() -> e.alterar(dados())).isInstanceOf(TransicaoInvalidaException.class);
    assertThatThrownBy(() -> e.comImagem("/x.png")).isInstanceOf(TransicaoInvalidaException.class);
  }

  static Stream<EstadoEvento> nonDraftStates() {
    return Stream.of(EstadoEvento.PUBLICADO, EstadoEvento.ENCERRADO, EstadoEvento.CANCELADO);
  }

  @Test
  void imageIsSetOnDraft() {
    assertThat(rascunho().comImagem("/api/inventario/imagens/a.png").imagemUrl())
        .isEqualTo("/api/inventario/imagens/a.png");
  }

  @Test
  void completeDraftIsPublished() {
    Evento e = com(EstadoEvento.RASCUNHO).publicar(COMPLETE, NOW);

    assertThat(e.estado()).isEqualTo(EstadoEvento.PUBLICADO);
  }

  @Test
  void allUnmetConditionsAreReportedTogether() {
    Evento e =
        new Evento(
            UUID.randomUUID(),
            OWNER,
            new DadosEvento("n", "d", "c", NOW.minusSeconds(5), "l", "c", NOW.minusSeconds(9)),
            null,
            EstadoEvento.RASCUNHO,
            NOW);

    assertThatThrownBy(() -> e.publicar(new Composicao(List.of(), false), NOW))
        .isInstanceOfSatisfying(
            PublicacaoNegadaException.class,
            ex ->
                assertThat(ex.pendencias())
                    .containsExactly("SEM_IMAGEM", "DATA_PASSADA", "SEM_MAPA", "SEM_LOTE"));
  }

  @Test
  void eventStartingExactlyNowIsNotInTheFuture() {
    Evento e =
        new Evento(
            UUID.randomUUID(),
            OWNER,
            new DadosEvento("n", "d", "c", NOW, "l", "c", NOW.minusSeconds(9)),
            "/i.png",
            EstadoEvento.RASCUNHO,
            NOW);

    assertThatThrownBy(() -> e.publicar(COMPLETE, NOW))
        .isInstanceOfSatisfying(
            PublicacaoNegadaException.class,
            ex -> assertThat(ex.pendencias()).containsExactly("DATA_PASSADA"));
  }

  @Test
  void missingSectorOrLotIsReportedSeparately() {
    Evento e = com(EstadoEvento.RASCUNHO);

    assertThatThrownBy(() -> e.publicar(new Composicao(COMPLETE.setores(), false), NOW))
        .isInstanceOfSatisfying(
            PublicacaoNegadaException.class,
            ex -> assertThat(ex.pendencias()).containsExactly("SEM_LOTE"));
    assertThatThrownBy(() -> e.publicar(new Composicao(List.of(), true), NOW))
        .isInstanceOfSatisfying(
            PublicacaoNegadaException.class,
            ex -> assertThat(ex.pendencias()).containsExactly("SEM_MAPA"));
  }

  /** Every (from, operation) pair of the state machine, valid or not. */
  static Stream<Arguments> transitions() {
    return Stream.of(
        Arguments.of(EstadoEvento.RASCUNHO, "publicar", EstadoEvento.PUBLICADO),
        Arguments.of(EstadoEvento.RASCUNHO, "encerrar", null),
        Arguments.of(EstadoEvento.RASCUNHO, "cancelar", EstadoEvento.CANCELADO),
        Arguments.of(EstadoEvento.PUBLICADO, "publicar", null),
        Arguments.of(EstadoEvento.PUBLICADO, "encerrar", EstadoEvento.ENCERRADO),
        Arguments.of(EstadoEvento.PUBLICADO, "cancelar", EstadoEvento.CANCELADO),
        Arguments.of(EstadoEvento.ENCERRADO, "publicar", null),
        Arguments.of(EstadoEvento.ENCERRADO, "encerrar", null),
        Arguments.of(EstadoEvento.ENCERRADO, "cancelar", null),
        Arguments.of(EstadoEvento.CANCELADO, "publicar", null),
        Arguments.of(EstadoEvento.CANCELADO, "encerrar", null),
        Arguments.of(EstadoEvento.CANCELADO, "cancelar", null));
  }

  @ParameterizedTest
  @MethodSource("transitions")
  void stateMachineAllowsOnlyTheDocumentedTransitions(
      EstadoEvento from, String operation, EstadoEvento expected) {
    Evento e = com(from);

    if (expected == null) {
      assertThatThrownBy(() -> apply(e, operation)).isInstanceOf(TransicaoInvalidaException.class);
    } else {
      assertThat(apply(e, operation).estado()).isEqualTo(expected);
    }
  }

  private static Evento apply(Evento e, String operation) {
    return switch (operation) {
      case "publicar" -> e.publicar(COMPLETE, NOW);
      case "encerrar" -> e.encerrar();
      default -> e.cancelar();
    };
  }
}
