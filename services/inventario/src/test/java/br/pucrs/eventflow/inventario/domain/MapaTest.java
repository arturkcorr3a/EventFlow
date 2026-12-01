package br.pucrs.eventflow.inventario.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import br.pucrs.eventflow.inventario.domain.DefinicaoSetor.DefinicaoFila;
import br.pucrs.eventflow.inventario.domain.DefinicaoSetor.Grade;
import br.pucrs.eventflow.inventario.domain.Mapa.FilaMapa;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MapaTest {

  private static DefinicaoSetor pista(String nome, Integer capacidade) {
    return new DefinicaoSetor(nome, "PISTA", capacidade, null, null);
  }

  private static DefinicaoSetor grade(String nome, Integer filas, Integer assentos) {
    return new DefinicaoSetor(nome, "NUMERADO", null, new Grade(filas, assentos), null);
  }

  private static DefinicaoSetor filas(String nome, DefinicaoFila... filas) {
    return new DefinicaoSetor(nome, "NUMERADO", null, null, List.of(filas));
  }

  private static List<String> problemas(DefinicaoSetor... setores) {
    return org.assertj.core.api.Assertions.catchThrowableOfType(
            MapaInvalidoException.class, () -> Mapa.de(List.of(setores)))
        .problemas();
  }

  @Test
  void generalAdmissionSectorKeepsItsCapacityAndHasNoRows() {
    Mapa mapa = Mapa.de(List.of(pista("Pista", 500)));

    assertThat(mapa.setores()).hasSize(1);
    assertThat(mapa.setores().get(0).tipo()).isEqualTo(TipoSetor.PISTA);
    assertThat(mapa.setores().get(0).capacidade()).isEqualTo(500);
    assertThat(mapa.setores().get(0).filas()).isEmpty();
  }

  @Test
  void gridExpandsToRowsWithSpreadsheetLabels() {
    Mapa mapa = Mapa.de(List.of(grade("Plateia", 3, 4)));

    assertThat(mapa.setores().get(0).filas())
        .containsExactly(new FilaMapa("A", 4), new FilaMapa("B", 4), new FilaMapa("C", 4));
    assertThat(mapa.setores().get(0).capacidade()).isEqualTo(12);
  }

  @Test
  void explicitRowsKeepTheirLabelsAndSizes() {
    Mapa mapa =
        Mapa.de(
            List.of(filas("Camarote", new DefinicaoFila("VIP1", 6), new DefinicaoFila("VIP2", 8))));

    assertThat(mapa.setores().get(0).filas())
        .containsExactly(new FilaMapa("VIP1", 6), new FilaMapa("VIP2", 8));
    assertThat(mapa.setores().get(0).capacidade()).isEqualTo(14);
  }

  @Test
  void spreadsheetLabelsRollOverAfterZ() {
    assertThat(Mapa.rotuloPlanilha(0)).isEqualTo("A");
    assertThat(Mapa.rotuloPlanilha(25)).isEqualTo("Z");
    assertThat(Mapa.rotuloPlanilha(26)).isEqualTo("AA");
    assertThat(Mapa.rotuloPlanilha(27)).isEqualTo("AB");
    assertThat(Mapa.rotuloPlanilha(51)).isEqualTo("AZ");
    assertThat(Mapa.rotuloPlanilha(52)).isEqualTo("BA");
    assertThat(Mapa.rotuloPlanilha(199)).isEqualTo("GR");
  }

  @Test
  void namesAreTrimmedAndOrderKept() {
    Mapa mapa = Mapa.de(List.of(pista("  Pista  ", 10), grade("Arquibancada", 1, 1)));

    assertThat(mapa.setores())
        .extracting(Mapa.SetorMapa::nome)
        .containsExactly("Pista", "Arquibancada");
  }

  @Test
  void emptyOrMissingMapIsInvalid() {
    assertThatThrownBy(() -> Mapa.de(List.of())).isInstanceOf(MapaInvalidoException.class);
    assertThatThrownBy(() -> Mapa.de(null)).isInstanceOf(MapaInvalidoException.class);
  }

  @Test
  void duplicateNamesAreInvalidIgnoringCase() {
    assertThat(problemas(pista("Pista", 10), pista("pista", 20)))
        .singleElement()
        .asString()
        .contains("Setor 2")
        .contains("já foi usado");
  }

  @Test
  void blankAndTooLongNamesAreInvalid() {
    assertThat(problemas(pista(" ", 10), pista("x".repeat(101), 10))).hasSize(2);
  }

  @Test
  void unknownTypeIsInvalid() {
    assertThat(problemas(new DefinicaoSetor("A", "VIP", 5, null, null)))
        .singleElement()
        .asString()
        .contains("PISTA ou NUMERADO");
    assertThat(problemas(new DefinicaoSetor("A", null, 5, null, null))).hasSize(1);
  }

  @Test
  void generalAdmissionCapacityBounds() {
    assertThat(problemas(pista("A", 0))).hasSize(1);
    assertThat(problemas(pista("A", null))).hasSize(1);
    assertThat(problemas(pista("A", Mapa.MAX_PISTA + 1))).hasSize(1);
    assertThat(Mapa.de(List.of(pista("A", 1))).setores()).hasSize(1);
    assertThat(Mapa.de(List.of(pista("A", Mapa.MAX_PISTA))).setores()).hasSize(1);
  }

  @Test
  void gridBounds() {
    assertThat(problemas(grade("A", 0, 5))).hasSize(1);
    assertThat(problemas(grade("A", 5, 0))).hasSize(1);
    assertThat(problemas(grade("A", 0, 0))).hasSize(2);
    assertThat(problemas(grade("A", Mapa.MAX_FILAS + 1, 5))).hasSize(1);
    assertThat(problemas(grade("A", 5, Mapa.MAX_ASSENTOS_POR_FILA + 1))).hasSize(1);
    assertThat(problemas(grade("A", null, null))).hasSize(2);
    assertThat(Mapa.de(List.of(grade("A", Mapa.MAX_FILAS, 10))).setores()).hasSize(1);
  }

  @Test
  void numberedSectorNeedsExactlyOneOfGridOrRows() {
    DefinicaoSetor both =
        new DefinicaoSetor(
            "A", "NUMERADO", null, new Grade(1, 1), List.of(new DefinicaoFila("A", 1)));
    DefinicaoSetor none = new DefinicaoSetor("B", "NUMERADO", null, null, null);

    assertThat(problemas(both)).singleElement().asString().contains("apenas uma");
    assertThat(problemas(none)).hasSize(1);
  }

  @Test
  void explicitRowProblems() {
    assertThat(problemas(filas("A", new DefinicaoFila("X", 5), new DefinicaoFila("X", 5))))
        .singleElement()
        .asString()
        .contains("repetido");
    assertThat(problemas(filas("A", new DefinicaoFila(" ", 5)))).hasSize(1);
    assertThat(problemas(filas("A", new DefinicaoFila("X", 0)))).hasSize(1);
    assertThat(problemas(filas("A", new DefinicaoFila("X", Mapa.MAX_ASSENTOS_POR_FILA + 1))))
        .hasSize(1);
    assertThat(problemas(filas("A", new DefinicaoFila("y".repeat(21), 5)))).hasSize(1);
  }

  @Test
  void tooManyExplicitRowsIsInvalid() {
    DefinicaoFila[] many = new DefinicaoFila[Mapa.MAX_FILAS + 1];
    for (int i = 0; i < many.length; i++) {
      many[i] = new DefinicaoFila("F" + i, 1);
    }

    assertThat(problemas(filas("A", many))).singleElement().asString().contains("no máximo");
  }

  @Test
  void totalSeatLimitOfTheEventIsEnforced() {
    // 5 sectors of 200 x 50 = 10000 seats each = 50000: allowed. One more seat: refused.
    DefinicaoSetor[] cinco = new DefinicaoSetor[5];
    for (int i = 0; i < 5; i++) {
      cinco[i] = grade("S" + i, 200, 50);
    }
    assertThat(Mapa.de(List.of(cinco)).setores()).hasSize(5);

    DefinicaoSetor[] seis = new DefinicaoSetor[6];
    System.arraycopy(cinco, 0, seis, 0, 5);
    seis[5] = grade("Extra", 1, 1);
    assertThat(problemas(seis)).singleElement().asString().contains("limite");
  }

  @Test
  void generalAdmissionDoesNotCountTowardTheSeatLimit() {
    assertThat(Mapa.de(List.of(pista("P", Mapa.MAX_PISTA), grade("N", 200, 250))).setores())
        .hasSize(2);
  }

  @Test
  void allProblemsAreReportedTogether() {
    assertThat(problemas(pista("A", 0), pista("A", 5), grade("B", 0, 0)))
        .hasSizeGreaterThanOrEqualTo(4);
  }

  // ---- seats in use that would disappear -------------------------------------------------------

  private static MapaAtual.Assento seat(String numero, EstadoAssento estado) {
    return new MapaAtual.Assento(UUID.randomUUID(), numero, estado);
  }

  private static MapaAtual atual(
      TipoSetor tipo, String setor, String fila, MapaAtual.Assento... a) {
    return new MapaAtual(
        List.of(
            new MapaAtual.Setor(
                UUID.randomUUID(),
                setor,
                tipo,
                a.length,
                List.of(new MapaAtual.Fila(UUID.randomUUID(), fila, List.of(a))))));
  }

  @Test
  void freeSeatsMayDisappear() {
    MapaAtual atual =
        atual(
            TipoSetor.NUMERADO,
            "Plateia",
            "A",
            seat("1", EstadoAssento.LIVRE),
            seat("2", EstadoAssento.LIVRE));

    assertThat(Mapa.de(List.of(pista("Outro", 5))).assentosEmUsoQueSairiam(atual)).isEmpty();
  }

  @Test
  void reservedAndSoldSeatsThatLeaveAreReportedWithTheirLabel() {
    MapaAtual atual =
        atual(
            TipoSetor.NUMERADO,
            "Plateia",
            "A",
            seat("1", EstadoAssento.LIVRE),
            seat("2", EstadoAssento.RESERVADO),
            seat("3", EstadoAssento.VENDIDO));

    // New grid has only 1 seat per row: seats 2 and 3 disappear.
    assertThat(Mapa.de(List.of(grade("Plateia", 1, 1))).assentosEmUsoQueSairiam(atual))
        .containsExactly("Plateia/A-2", "Plateia/A-3");
  }

  @Test
  void seatsInUseThatStayAreNotReported() {
    MapaAtual atual =
        atual(
            TipoSetor.NUMERADO,
            "Plateia",
            "A",
            seat("1", EstadoAssento.VENDIDO),
            seat("2", EstadoAssento.RESERVADO));

    assertThat(Mapa.de(List.of(grade("Plateia", 3, 5))).assentosEmUsoQueSairiam(atual)).isEmpty();
  }

  @Test
  void renamingTheSectorOrTheRowRemovesItsSeats() {
    MapaAtual atual = atual(TipoSetor.NUMERADO, "Plateia", "A", seat("1", EstadoAssento.VENDIDO));

    assertThat(Mapa.de(List.of(grade("Plateia 2", 1, 5))).assentosEmUsoQueSairiam(atual))
        .containsExactly("Plateia/A-1");
    assertThat(
            Mapa.de(List.of(filas("Plateia", new DefinicaoFila("Z", 5))))
                .assentosEmUsoQueSairiam(atual))
        .containsExactly("Plateia/A-1");
  }

  @Test
  void changingTheSectorTypeRemovesItsSeats() {
    MapaAtual atual = atual(TipoSetor.NUMERADO, "Plateia", "A", seat("1", EstadoAssento.RESERVADO));

    assertThat(Mapa.de(List.of(pista("Plateia", 100))).assentosEmUsoQueSairiam(atual))
        .containsExactly("Plateia/A-1");
  }

  @Test
  void nonNumericSeatNumbersCountAsRemoved() {
    MapaAtual atual = atual(TipoSetor.NUMERADO, "Plateia", "A", seat("X9", EstadoAssento.VENDIDO));

    assertThat(Mapa.de(List.of(grade("Plateia", 1, 5))).assentosEmUsoQueSairiam(atual))
        .containsExactly("Plateia/A-X9");
  }

  @Test
  void generalAdmissionSectorsHaveNoSeatsToLose() {
    MapaAtual atual =
        new MapaAtual(
            List.of(
                new MapaAtual.Setor(UUID.randomUUID(), "Pista", TipoSetor.PISTA, 10, List.of())));

    assertThat(Mapa.de(List.of(pista("Pista", 5))).assentosEmUsoQueSairiam(atual)).isEmpty();
  }
}
