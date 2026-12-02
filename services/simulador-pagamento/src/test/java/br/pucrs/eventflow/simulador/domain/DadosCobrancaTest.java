package br.pucrs.eventflow.simulador.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Validation of the charge fields (scenario "Campos inválidos" of the simulador spec). */
class DadosCobrancaTest {

  private static final String URL = "http://checkout:8083/api/checkout/webhooks/pagamentos";

  @Test
  void acceptsValidFields() {
    DadosCobranca dados =
        DadosCobranca.validar("pag-1", new BigDecimal("150.00"), CartoesTeste.APROVADO, URL);

    assertThat(dados.cartaoFinal()).isEqualTo("1111");
    assertThat(dados.urlRetorno().toString()).isEqualTo(URL);
  }

  @Test
  void namesEveryInvalidField() {
    assertThatThrownBy(() -> DadosCobranca.validar(" ", BigDecimal.ZERO, "4111abc", "/webhook"))
        .isInstanceOfSatisfying(
            CobrancaInvalidaException.class,
            e ->
                assertThat(e.campos())
                    .containsExactly("referencia", "valor", "numeroCartao", "urlRetorno"));
  }

  @Test
  void rejectsMissingFields() {
    assertThatThrownBy(() -> DadosCobranca.validar(null, null, null, null))
        .isInstanceOfSatisfying(
            CobrancaInvalidaException.class, e -> assertThat(e.campos()).hasSize(4));
  }

  @Test
  void rejectsTooLongReferenceAndMoreThanTwoDecimals() {
    assertThatThrownBy(
            () ->
                DadosCobranca.validar(
                    "x".repeat(101), new BigDecimal("10.001"), CartoesTeste.APROVADO, URL))
        .isInstanceOfSatisfying(
            CobrancaInvalidaException.class,
            e -> assertThat(e.campos()).containsExactly("referencia", "valor"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"ftp://checkout/webhook", "http://", "not a url", "mailto:a@b.c", "https:///x"})
  void rejectsCallbackUrlsThatAreNotAbsoluteHttp(String url) {
    assertThatThrownBy(
            () -> DadosCobranca.validar("pag-1", BigDecimal.TEN, CartoesTeste.APROVADO, url))
        .isInstanceOfSatisfying(
            CobrancaInvalidaException.class,
            e -> assertThat(e.campos()).containsExactly("urlRetorno"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"41111111111", "41111111111111111111", "4111 1111 1111 1111"})
  void rejectsCardNumbersOutsideTwelveToNineteenDigits(String card) {
    assertThatThrownBy(() -> DadosCobranca.validar("pag-1", BigDecimal.TEN, card, URL))
        .isInstanceOf(CobrancaInvalidaException.class);
  }

  @Test
  void hashIgnoresTrailingZerosAndChangesWithTheFields() {
    DadosCobranca a =
        DadosCobranca.validar("pag-1", new BigDecimal("150"), "4111111111111111", URL);
    DadosCobranca b =
        DadosCobranca.validar("pag-1", new BigDecimal("150.00"), "4111111111111111", URL);
    DadosCobranca c =
        DadosCobranca.validar("pag-1", new BigDecimal("151.00"), "4111111111111111", URL);

    assertThat(a.hash()).isEqualTo(b.hash()).hasSize(64);
    assertThat(c.hash()).isNotEqualTo(a.hash());
  }
}
