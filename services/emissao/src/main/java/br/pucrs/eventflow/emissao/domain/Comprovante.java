package br.pucrs.eventflow.emissao.domain;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * The receipt e-mail of an order (US-36, design D5 and D6): subject, plain text and HTML bodies
 * with the buyer, the order, the event, each ticket with its sector, seat and price, the total
 * paid, and the name of the PDF attached for each ticket. Built from the copies kept in {@code
 * INGRESSO}.
 */
public final class Comprovante {

  static final String PISTA = "Pista — sem assento marcado";

  private static final ZoneId BRASILIA = ZoneId.of("America/Sao_Paulo");
  private static final DateTimeFormatter DATA =
      DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(BRASILIA);

  private final UUID pedidoId;
  private final List<Ingresso> ingressos;

  private Comprovante(UUID pedidoId, List<Ingresso> ingressos) {
    this.pedidoId = pedidoId;
    this.ingressos = ingressos;
  }

  /**
   * The receipt of the tickets of one order.
   *
   * @throws IllegalArgumentException when there is no ticket or they are of different orders
   */
  public static Comprovante de(List<Ingresso> ingressos) {
    Objects.requireNonNull(ingressos, "ingressos");
    if (ingressos.isEmpty()) {
      throw new IllegalArgumentException("a receipt needs at least one ticket");
    }
    UUID pedidoId = ingressos.get(0).pedidoId();
    if (ingressos.stream().anyMatch(ingresso -> !ingresso.pedidoId().equals(pedidoId))) {
      throw new IllegalArgumentException("tickets of different orders");
    }
    return new Comprovante(pedidoId, List.copyOf(ingressos));
  }

  /** The tickets, in the order they are listed and attached. */
  public List<Ingresso> ingressos() {
    return ingressos;
  }

  /** The total paid: the sum of the prices of the tickets. */
  public BigDecimal total() {
    return ingressos.stream().map(Ingresso::precoUnitario).reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  /** "Seus ingressos para &lt;event&gt;". */
  public String assunto() {
    return "Seus ingressos para " + evento().eventoNome();
  }

  /** The name of the PDF of the ticket in the e-mail. */
  public static String nomeAnexo(Ingresso ingresso) {
    return "ingresso-" + ingresso.codigo() + ".pdf";
  }

  /** The plain text body. */
  public String texto() {
    Ingresso evento = evento();
    StringBuilder text = new StringBuilder();
    text.append("Olá, ").append(evento.titularNome()).append("!\n\n");
    text.append("Seu pagamento foi confirmado e seus ingressos estão anexados a este e-mail.\n\n");
    text.append("Pedido: ").append(pedidoId).append('\n');
    text.append("Evento: ").append(evento.eventoNome()).append('\n');
    text.append("Data e hora: ").append(data(evento)).append('\n');
    text.append("Local: ").append(evento.eventoLocal()).append("\n\n");
    text.append("Ingressos:\n");
    for (Ingresso ingresso : ingressos) {
      text.append("- ")
          .append(ingresso.setorNome())
          .append(" · ")
          .append(lugar(ingresso))
          .append(" · código ")
          .append(ingresso.codigo())
          .append(" · ")
          .append(reais(ingresso.precoUnitario()))
          .append('\n');
    }
    text.append("\nTotal pago: ").append(reais(total())).append("\n\n");
    text.append("Apresente o QR Code de cada ingresso na entrada do evento.\n");
    return text.toString();
  }

  /** The HTML body, with every value escaped. */
  public String html() {
    Ingresso evento = evento();
    StringBuilder html = new StringBuilder();
    html.append("<!DOCTYPE html><html lang=\"pt-BR\"><body>");
    html.append("<p>Olá, ").append(escape(evento.titularNome())).append("!</p>");
    html.append(
        "<p>Seu pagamento foi confirmado e seus ingressos estão anexados a este e-mail.</p>");
    html.append("<p><strong>Pedido:</strong> ").append(pedidoId).append("<br>");
    html.append("<strong>Evento:</strong> ").append(escape(evento.eventoNome())).append("<br>");
    html.append("<strong>Data e hora:</strong> ").append(escape(data(evento))).append("<br>");
    html.append("<strong>Local:</strong> ").append(escape(evento.eventoLocal())).append("</p>");
    html.append("<table><thead><tr><th>Setor</th><th>Lugar</th><th>Código</th><th>Preço</th>");
    html.append("</tr></thead><tbody>");
    for (Ingresso ingresso : ingressos) {
      html.append("<tr><td>")
          .append(escape(ingresso.setorNome()))
          .append("</td><td>")
          .append(escape(lugar(ingresso)))
          .append("</td><td>")
          .append(escape(ingresso.codigo()))
          .append("</td><td>")
          .append(escape(reais(ingresso.precoUnitario())))
          .append("</td></tr>");
    }
    html.append("</tbody></table>");
    html.append("<p><strong>Total pago:</strong> ").append(escape(reais(total()))).append("</p>");
    html.append("<p>Apresente o QR Code de cada ingresso na entrada do evento.</p>");
    html.append("</body></html>");
    return html.toString();
  }

  /** {@code value} in Brazilian reais: {@code R$ 1.234,56}. */
  static String reais(BigDecimal value) {
    DecimalFormat format =
        new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.of("pt", "BR")));
    return "R$ " + format.format(value);
  }

  /** {@code text} with the HTML special characters escaped. */
  static String escape(String text) {
    StringBuilder escaped = new StringBuilder(text.length());
    for (char c : text.toCharArray()) {
      switch (c) {
        case '&' -> escaped.append("&amp;");
        case '<' -> escaped.append("&lt;");
        case '>' -> escaped.append("&gt;");
        case '"' -> escaped.append("&quot;");
        case '\'' -> escaped.append("&#39;");
        default -> escaped.append(c);
      }
    }
    return escaped.toString();
  }

  private Ingresso evento() {
    return ingressos.get(0);
  }

  private static String data(Ingresso ingresso) {
    return DATA.format(ingresso.eventoDataHora()) + " (horário de Brasília)";
  }

  private static String lugar(Ingresso ingresso) {
    return ingresso.assentoRotulo() == null ? PISTA : ingresso.assentoRotulo();
  }
}
