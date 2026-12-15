package br.pucrs.eventflow.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Scenarios of "Validação do CNPJ" in the gestao-organizadores spec. */
class CnpjTest {

  @ParameterizedTest
  @ValueSource(strings = {"11.222.333/0001-81", "11222333000181", " 11 222 333 0001 81 "})
  void numericCnpjWithOrWithoutMaskIsKeptWithoutIt(String input) {
    assertThat(Cnpj.parse(input).value()).isEqualTo("11222333000181");
  }

  @ParameterizedTest
  @ValueSource(strings = {"12.ABC.345/01DE-35", "12.abc.345/01de-35", "12ABC34501DE35"})
  void alphanumericCnpjIsKeptInUpperCase(String input) {
    assertThat(Cnpj.parse(input).value()).isEqualTo("12ABC34501DE35");
  }

  @ParameterizedTest
  @ValueSource(strings = {"04.252.011/0001-10", "60.701.190/0001-04"})
  void otherValidCnpjsAreAccepted(String input) {
    assertThat(Cnpj.parse(input).value()).hasSize(14);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "11.222.333/0001-82", // wrong second check digit
        "11.222.333/0001-91", // wrong first check digit
        "12ABC34501DE36", // alphanumeric, wrong check digit
        "00.000.000/0000-00", // a single repeated character
        "11111111111111",
        "1122233300018", // 13 characters
        "112223330001811", // 15 characters
        "11222333000A81", // letter among the check digits
        "11222333#00181", // character outside letters and digits
        "",
        "   "
      })
  void invalidCnpjIsRefused(String input) {
    assertThatThrownBy(() -> Cnpj.parse(input)).isInstanceOf(CnpjInvalidoException.class);
  }

  @ParameterizedTest
  @NullSource
  void missingCnpjIsRefused(String input) {
    assertThatThrownBy(() -> Cnpj.parse(input)).isInstanceOf(CnpjInvalidoException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"11.222.333/0001-81", "a1222333000181"})
  void constructorRequiresTheValueWithoutMask(String input) {
    assertThatThrownBy(() -> new Cnpj(input)).isInstanceOf(CnpjInvalidoException.class);
  }
}
