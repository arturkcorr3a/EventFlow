package br.pucrs.eventflow.emissao.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Requirement "E-mail do comprovante com os PDFs" of the notificacao-comprovante spec (US-36). */
class ComprovanteTest {

  static final UUID PEDIDO = UUID.fromString("0b9d5e2c-7a14-4f3e-8c61-5d2e9a4b7c30");

  static Ingresso ingresso(
      UUID pedido, String evento, String titular, String assento, String codigo, String preco) {
    return new Ingresso(
        UUID.randomUUID(),
        pedido,
        UUID.randomUUID(),
        UUID.randomUUID(),
        UUID.randomUUID(),
        assento == null ? null : UUID.randomUUID(),
        UUID.randomUUID(),
        codigo,
        evento,
        Instant.parse("2027-01-15T22:00:00Z"),
        "Arena Porto Alegre",
        assento == null ? "Pista" : "Cadeira Inferior",
        assento,
        titular,
        new BigDecimal(preco),
        "token",
        "x.pdf",
        EstadoIngresso.EMITIDO,
        Instant.parse("2026-12-01T15:30:05Z"));
  }

  static Comprovante pedido() {
    return Comprovante.de(
        List.of(
            ingresso(
                PEDIDO,
                "Festival de Verão",
                "Maria Silva",
                "Fila C, assento 12",
                "7K3M-Q9TB-2XHR",
                "250.00"),
            ingresso(PEDIDO, "Festival de Verão", "Maria Silva", null, "2XHR-7K3M-Q9TB", "90.00")));
  }

  @Test
  void subjectHasTheEvent() {
    assertThat(pedido().assunto()).isEqualTo("Seus ingressos para Festival de Verão");
  }

  @Test
  void textHasTheOrderTheEventTheTicketsThePricesAndTheTotal() {
    assertThat(pedido().texto())
        .contains("Maria Silva")
        .contains(PEDIDO.toString())
        .contains("Festival de Verão")
        .contains("15/01/2027 19:00 (horário de Brasília)")
        .contains("Arena Porto Alegre")
        .contains("Fila C, assento 12")
        .contains("Pista — sem assento marcado")
        .contains("7K3M-Q9TB-2XHR")
        .contains("2XHR-7K3M-Q9TB")
        .contains("R$ 250,00")
        .contains("R$ 90,00")
        .contains("Total pago: R$ 340,00");
  }

  @Test
  void htmlHasTheSameContent() {
    assertThat(pedido().html())
        .contains("Festival de Verão")
        .contains("Pista — sem assento marcado")
        .contains("R$ 250,00")
        .contains("R$ 340,00");
  }

  @Test
  void htmlEscapesTheValues() {
    Comprovante comprovante =
        Comprovante.de(
            List.of(
                ingresso(
                    PEDIDO, "Rock & <Roll>", "Ana \"Zé\" O'Neil", null, "7K3M-Q9TB-2XHR", "10")));

    assertThat(comprovante.html())
        .contains("Rock &amp; &lt;Roll&gt;")
        .contains("Ana &quot;Zé&quot; O&#39;Neil")
        .doesNotContain("<Roll>");
  }

  @Test
  void totalIsTheSumOfThePricesInReais() {
    assertThat(pedido().total()).isEqualByComparingTo("340.00");
    assertThat(Comprovante.reais(new BigDecimal("1234.5"))).isEqualTo("R$ 1.234,50");
    assertThat(Comprovante.reais(BigDecimal.ZERO)).isEqualTo("R$ 0,00");
  }

  @Test
  void attachmentIsNamedAfterTheCode() {
    Ingresso ingresso = pedido().ingressos().get(0);

    assertThat(Comprovante.nomeAnexo(ingresso)).isEqualTo("ingresso-7K3M-Q9TB-2XHR.pdf");
  }

  @Test
  void receiptNeedsTicketsOfOneOrder() {
    assertThatThrownBy(() -> Comprovante.de(List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                Comprovante.de(
                    List.of(
                        ingresso(PEDIDO, "A", "B", null, "7K3M-Q9TB-2XHR", "1"),
                        ingresso(UUID.randomUUID(), "A", "B", null, "7K3M-Q9TB-2XHS", "1"))))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
