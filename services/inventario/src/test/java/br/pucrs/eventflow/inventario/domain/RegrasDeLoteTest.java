package br.pucrs.eventflow.inventario.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.inventario.domain.ConflitoDeLoteException.Codigo;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegrasDeLoteTest {

  private static final Instant T0 = Instant.parse("2026-12-01T12:00:00Z");
  private static final UUID SETOR = UUID.randomUUID();

  private static DadosLote dados(String preco, Integer quantidade, int fromH, int toH) {
    return new DadosLote(
        SETOR,
        "Lote",
        preco == null ? null : new BigDecimal(preco),
        quantidade,
        T0.plusSeconds(fromH * 3600L),
        T0.plusSeconds(toH * 3600L));
  }

  private static Lote existing(int quantidade, int fromH, int toH) {
    return Lote.novo(dados("10.00", quantidade, fromH, toH));
  }

  private static List<String> problems(DadosLote d) {
    return org.assertj.core.api.Assertions.catchThrowableOfType(
            LoteInvalidoException.class, () -> RegrasDeLote.validar(d, 1000, List.of()))
        .problemas();
  }

  @Test
  void validLotPasses() {
    assertThatCode(() -> RegrasDeLote.validar(dados("50.00", 100, 0, 10), 1000, List.of()))
        .doesNotThrowAnyException();
  }

  @Test
  void priceBounds() {
    assertThat(problems(dados(null, 1, 0, 1))).hasSize(1);
    assertThat(problems(dados("-0.01", 1, 0, 1))).hasSize(1);
    assertThat(problems(dados("100000000.00", 1, 0, 1))).hasSize(1);
    assertThat(problems(dados("10.999", 1, 0, 1))).hasSize(1);
    assertThatCode(() -> RegrasDeLote.validar(dados("0", 1, 0, 1), 10, List.of()))
        .doesNotThrowAnyException();
    assertThatCode(() -> RegrasDeLote.validar(dados("99999999.99", 1, 0, 1), 10, List.of()))
        .doesNotThrowAnyException();
    assertThatCode(() -> RegrasDeLote.validar(dados("10.500", 1, 0, 1), 10, List.of()))
        .doesNotThrowAnyException(); // trailing zeros are not extra decimals
  }

  @Test
  void quantityBounds() {
    assertThat(problems(dados("1", 0, 0, 1))).hasSize(1);
    assertThat(problems(dados("1", null, 0, 1))).hasSize(1);
    assertThat(problems(dados("1", RegrasDeLote.QUANTIDADE_MAXIMA + 1, 0, 1))).hasSize(1);
  }

  @Test
  void periodMustStartBeforeItEnds() {
    assertThat(problems(dados("1", 1, 5, 5))).hasSize(1);
    assertThat(problems(dados("1", 1, 6, 5))).hasSize(1);
    DadosLote semDatas = new DadosLote(SETOR, "L", BigDecimal.ONE, 1, null, null);
    assertThat(problems(semDatas)).hasSize(1);
  }

  @Test
  void nameAndSectorAreRequired() {
    assertThat(problems(new DadosLote(null, " ", BigDecimal.ONE, 1, T0, T0.plusSeconds(1))))
        .hasSize(2);
    assertThat(
            problems(
                new DadosLote(SETOR, "x".repeat(101), BigDecimal.ONE, 1, T0, T0.plusSeconds(1))))
        .hasSize(1);
  }

  @Test
  void allProblemsComeTogether() {
    assertThat(problems(new DadosLote(null, null, null, null, null, null))).hasSize(5);
  }

  @Test
  void contiguousLotsAreAccepted() {
    assertThatCode(
            () -> RegrasDeLote.validar(dados("1", 10, 10, 20), 1000, List.of(existing(10, 0, 10))))
        .doesNotThrowAnyException();
    assertThatCode(
            () -> RegrasDeLote.validar(dados("1", 10, 0, 10), 1000, List.of(existing(10, 10, 20))))
        .doesNotThrowAnyException();
  }

  @Test
  void overlappingLotsAreRefusedInEveryShape() {
    List<Lote> others = List.of(existing(10, 10, 20));

    for (int[] period : new int[][] {{5, 11}, {19, 30}, {12, 15}, {5, 30}, {10, 20}}) {
      assertThatThrownBy(
              () -> RegrasDeLote.validar(dados("1", 10, period[0], period[1]), 1000, others))
          .isInstanceOfSatisfying(
              ConflitoDeLoteException.class,
              e -> assertThat(e.codigo()).isEqualTo(Codigo.PERIODO_SOBREPOSTO));
    }
  }

  @Test
  void capacityIsAnInclusiveLimit() {
    List<Lote> others = List.of(existing(200, 0, 10), existing(200, 10, 20));

    assertThatCode(() -> RegrasDeLote.validar(dados("1", 100, 20, 30), 500, others))
        .doesNotThrowAnyException();
    assertThatThrownBy(() -> RegrasDeLote.validar(dados("1", 101, 20, 30), 500, others))
        .isInstanceOfSatisfying(
            ConflitoDeLoteException.class,
            e -> assertThat(e.codigo()).isEqualTo(Codigo.CAPACIDADE_EXCEDIDA));
  }

  @Test
  void fieldProblemsComeBeforeConflicts() {
    List<Lote> others = List.of(existing(500, 0, 10));

    assertThatThrownBy(() -> RegrasDeLote.validar(dados("1", 0, 5, 8), 100, others))
        .isInstanceOf(LoteInvalidoException.class);
  }

  @Test
  void newLotHasAllTicketsAndTrimmedName() {
    Lote l =
        Lote.novo(new DadosLote(SETOR, "  1º lote ", BigDecimal.TEN, 30, T0, T0.plusSeconds(60)));

    assertThat(l.nome()).isEqualTo("1º lote");
    assertThat(l.quantidadeDisponivel()).isEqualTo(30);
    assertThat(l.semVendas()).isTrue();
    assertThat(l.esgotado()).isFalse();
  }

  @Test
  void changedLotKeepsIdentityAndResetsAvailability() {
    Lote l = existing(30, 0, 10);

    Lote changed = l.com(dados("20.00", 50, 0, 10));

    assertThat(changed.id()).isEqualTo(l.id());
    assertThat(changed.setorId()).isEqualTo(l.setorId());
    assertThat(changed.quantidade()).isEqualTo(50);
    assertThat(changed.quantidadeDisponivel()).isEqualTo(50);
  }

  @Test
  void lotWithReservedTicketsHasSales() {
    Lote l = existing(30, 0, 10);
    Lote sold = new Lote(l.id(), SETOR, "x", 1, l.preco(), 30, 29, l.inicioVenda(), l.fimVenda());

    assertThat(sold.semVendas()).isFalse();
  }
}
