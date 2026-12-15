package br.pucrs.eventflow.inventario.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Rules a lot must meet: valid fields, no overlap with the sector's other lots, fits capacity. */
public final class RegrasDeLote {

  /** Largest price, in reais. */
  public static final BigDecimal PRECO_MAXIMO = new BigDecimal("99999999.99");

  /** Largest quantity of one lot. */
  public static final int QUANTIDADE_MAXIMA = 1_000_000;

  static final int MAX_NOME = 100;

  private RegrasDeLote() {}

  /**
   * Checks the fields, then the overlap, then the capacity.
   *
   * @param dados the lot being created or the new fields of one being changed
   * @param capacidadeSetor capacity of the sector of the lot
   * @param outros the other lots of the sector (not the one being changed)
   */
  public static void validar(DadosLote dados, int capacidadeSetor, List<Lote> outros) {
    campos(dados);
    for (Lote outro : outros) {
      boolean sobrepoe =
          dados.inicioVenda().isBefore(outro.fimVenda())
              && outro.inicioVenda().isBefore(dados.fimVenda());
      if (sobrepoe) {
        throw new ConflitoDeLoteException(ConflitoDeLoteException.Codigo.PERIODO_SOBREPOSTO);
      }
    }
    long alocado = outros.stream().mapToLong(Lote::quantidade).sum();
    if (alocado + dados.quantidade() > capacidadeSetor) {
      throw new ConflitoDeLoteException(ConflitoDeLoteException.Codigo.CAPACIDADE_EXCEDIDA);
    }
  }

  private static void campos(DadosLote d) {
    List<String> problemas = new ArrayList<>();
    if (d.setorId() == null) {
      problemas.add("O setor é obrigatório.");
    }
    if (d.nome() == null || d.nome().isBlank() || d.nome().trim().length() > MAX_NOME) {
      problemas.add("O nome é obrigatório e tem até " + MAX_NOME + " caracteres.");
    }
    if (d.preco() == null
        || d.preco().signum() < 0
        || d.preco().compareTo(PRECO_MAXIMO) > 0
        || d.preco().stripTrailingZeros().scale() > 2) {
      problemas.add("O preço deve ficar entre 0 e 99999999,99, com no máximo duas casas decimais.");
    }
    if (d.quantidade() == null || d.quantidade() < 1 || d.quantidade() > QUANTIDADE_MAXIMA) {
      problemas.add("A quantidade deve estar entre 1 e " + QUANTIDADE_MAXIMA + ".");
    }
    if (d.inicioVenda() == null || d.fimVenda() == null) {
      problemas.add("O início e o fim da venda são obrigatórios.");
    } else if (!d.inicioVenda().isBefore(d.fimVenda())) {
      problemas.add("O início da venda deve ser anterior ao fim.");
    }
    if (!problemas.isEmpty()) {
      throw new LoteInvalidoException(problemas);
    }
  }
}
