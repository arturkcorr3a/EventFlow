package br.pucrs.eventflow.emissao.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The receipt of an order to be sent to the buyer ({@code NOTIFICACAO}, US-36): its state, how many
 * times it was tried, the last error and when the next try is due.
 */
public record Notificacao(
    UUID id,
    UUID pedidoId,
    CanalNotificacao canal,
    String destinatario,
    EstadoNotificacao estado,
    int tentativas,
    String ultimoErro,
    Instant criadaEm,
    Instant proximaTentativaEm,
    Instant enviadaEm) {

  /** The longest error message kept. */
  static final int MAX_ERRO = 1000;

  /** Requires the identity, the recipient, the state and the instants. */
  public Notificacao {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(pedidoId, "pedidoId");
    Objects.requireNonNull(canal, "canal");
    Objects.requireNonNull(destinatario, "destinatario");
    Objects.requireNonNull(estado, "estado");
    Objects.requireNonNull(criadaEm, "criadaEm");
    Objects.requireNonNull(proximaTentativaEm, "proximaTentativaEm");
  }

  /** A new e-mail receipt of the order, to be sent at once. */
  public static Notificacao pendente(UUID id, UUID pedidoId, String destinatario, Instant agora) {
    return new Notificacao(
        id,
        pedidoId,
        CanalNotificacao.EMAIL,
        destinatario,
        EstadoNotificacao.PENDENTE,
        0,
        null,
        agora,
        agora,
        null);
  }

  /**
   * The notification after an attempt that sent the e-mail.
   *
   * @throws IllegalStateException when it is not pending
   */
  public Notificacao registrarEnvio(Instant agora) {
    requirePendente();
    return new Notificacao(
        id,
        pedidoId,
        canal,
        destinatario,
        EstadoNotificacao.ENVIADA,
        tentativas + 1,
        ultimoErro,
        criadaEm,
        proximaTentativaEm,
        agora);
  }

  /**
   * The notification after an attempt that failed with {@code erro}: pending again after the wait
   * of the policy, or {@code FALHA} when no attempt is left.
   *
   * @throws IllegalStateException when it is not pending
   */
  public Notificacao registrarFalha(String erro, Instant agora, PoliticaRetentativa politica) {
    requirePendente();
    int feitas = tentativas + 1;
    boolean desistir = politica.esgotada(feitas);
    return new Notificacao(
        id,
        pedidoId,
        canal,
        destinatario,
        desistir ? EstadoNotificacao.FALHA : EstadoNotificacao.PENDENTE,
        feitas,
        truncate(erro),
        criadaEm,
        desistir ? proximaTentativaEm : agora.plus(politica.esperaApos(feitas)),
        null);
  }

  private void requirePendente() {
    if (estado != EstadoNotificacao.PENDENTE) {
      throw new IllegalStateException("notification " + id + " is " + estado);
    }
  }

  private static String truncate(String erro) {
    String text = erro == null || erro.isBlank() ? "unknown error" : erro.strip();
    return text.length() <= MAX_ERRO ? text : text.substring(0, MAX_ERRO);
  }
}
