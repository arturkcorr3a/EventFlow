package br.pucrs.eventflow.emissao.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Fields of the document of a ticket (ingresso-pdf spec, US-35). */
class DadosIngressoTest {

  static final UUID INGRESSO = UUID.fromString("3f2b8c1e-5a6d-4e7f-9b0a-1c2d3e4f5a6b");
  static final UUID EVENTO = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
  static final Instant EMITIDO = Instant.parse("2026-12-01T15:30:05Z");

  /** The numbered-sector ticket of the scenarios of the spec. */
  static DadosIngresso numerado() {
    return dados("7K3M-Q9TB-2XHR", "Festival de Verão", "Fila C, assento 12", "Maria Silva");
  }

  static DadosIngresso dados(String codigo, String evento, String assento, String titular) {
    return new DadosIngresso(
        INGRESSO,
        codigo,
        EVENTO,
        evento,
        Instant.parse("2027-01-15T22:00:00Z"),
        "Arena Porto Alegre",
        "Cadeira Inferior",
        assento,
        titular,
        EMITIDO);
  }

  @Test
  void numberedSectorTicket() {
    DadosIngresso dados = numerado();

    assertThat(dados.isPista()).isFalse();
    assertThat(dados.claims())
        .isEqualTo(new ClaimsIngresso(INGRESSO, "7K3M-Q9TB-2XHR", EVENTO, EMITIDO));
  }

  @Test
  void blankSeatIsStandingPlace() {
    assertThat(dados("7K3M-Q9TB-2XHR", "Show", null, "Ana").isPista()).isTrue();
    assertThat(dados("7K3M-Q9TB-2XHR", "Show", "  ", "Ana").assentoRotulo()).isNull();
  }

  @Test
  void textIsStrippedAndTheInstantKeepsWholeSeconds() {
    DadosIngresso dados =
        new DadosIngresso(
            INGRESSO,
            "7K3M-Q9TB-2XHR",
            EVENTO,
            "  Show  ",
            Instant.parse("2027-01-15T22:00:00Z"),
            " Arena ",
            " Pista ",
            null,
            " Ana ",
            Instant.parse("2026-12-01T15:30:05.987654Z"));

    assertThat(dados.eventoNome()).isEqualTo("Show");
    assertThat(dados.titularNome()).isEqualTo("Ana");
    assertThat(dados.emitidoEm()).isEqualTo(EMITIDO);
  }

  @Test
  void missingOrBlankFieldsAreRejected() {
    assertThatThrownBy(() -> dados("7K3M-Q9TB-2XHR", " ", null, "Ana"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("eventoNome");
    assertThatThrownBy(() -> dados("7K3M-Q9TB-2XHR", "Show", null, null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("titularNome");
    assertThatThrownBy(
            () ->
                new DadosIngresso(
                    null,
                    "7K3M-Q9TB-2XHR",
                    EVENTO,
                    "Show",
                    EMITIDO,
                    "Arena",
                    "Pista",
                    null,
                    "Ana",
                    EMITIDO))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("ingressoId");
    assertThatThrownBy(
            () ->
                new DadosIngresso(
                    INGRESSO,
                    "7K3M-Q9TB-2XHR",
                    EVENTO,
                    "Show",
                    EMITIDO,
                    "Arena",
                    "Pista",
                    null,
                    "Ana",
                    null))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("emitidoEm");
  }

  @Test
  void codeOutOfFormatIsRejected() {
    assertThatThrownBy(() -> dados("ABC", "Show", null, "Ana"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("codigo");
  }

  @Test
  void pdfReferenceIsTheFileNameOfTheTicket() {
    assertThat(DocumentoIngresso.pdfRefDe(INGRESSO))
        .isEqualTo("3f2b8c1e-5a6d-4e7f-9b0a-1c2d3e4f5a6b.pdf");
  }
}
