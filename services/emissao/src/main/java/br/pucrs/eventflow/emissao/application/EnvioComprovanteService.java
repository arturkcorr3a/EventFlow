package br.pucrs.eventflow.emissao.application;

import br.pucrs.eventflow.emissao.domain.Comprovante;
import br.pucrs.eventflow.emissao.domain.EstadoNotificacao;
import br.pucrs.eventflow.emissao.domain.Ingresso;
import br.pucrs.eventflow.emissao.domain.Notificacao;
import br.pucrs.eventflow.emissao.domain.PoliticaRetentativa;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends the receipt e-mails (US-36, design D4): one due pending notification per call, with the
 * tickets of the order and their PDFs, recording the attempt whether it worked or not. A failure of
 * the e-mail server never escapes: it is counted and retried by the policy.
 */
@Service
public class EnvioComprovanteService {

  private static final Logger LOG = LoggerFactory.getLogger(EnvioComprovanteService.class);

  private final NotificacaoRepository notificacoes;
  private final IngressoRepository ingressos;
  private final PdfStorage pdfs;
  private final EmailSender email;
  private final PoliticaRetentativa politica;
  private final Clock clock;

  /** Creates the use case with the retry policy of the configuration. */
  @Autowired
  public EnvioComprovanteService(
      NotificacaoRepository notificacoes,
      IngressoRepository ingressos,
      PdfStorage pdfs,
      EmailSender email,
      Clock clock,
      @Value("${emissao.notificacao.max-tentativas}") int maxTentativas,
      @Value("${emissao.notificacao.espera-inicial}") Duration esperaInicial) {
    this(
        notificacoes,
        ingressos,
        pdfs,
        email,
        clock,
        new PoliticaRetentativa(maxTentativas, esperaInicial));
  }

  EnvioComprovanteService(
      NotificacaoRepository notificacoes,
      IngressoRepository ingressos,
      PdfStorage pdfs,
      EmailSender email,
      Clock clock,
      PoliticaRetentativa politica) {
    this.notificacoes = notificacoes;
    this.ingressos = ingressos;
    this.pdfs = pdfs;
    this.email = email;
    this.clock = clock;
    this.politica = politica;
  }

  /**
   * Tries to send the pending notification that is due and waits the longest.
   *
   * @return whether there was one to try
   */
  @Transactional
  public boolean enviarProxima() {
    Instant agora = clock.instant();
    Optional<Notificacao> proxima = notificacoes.travarProximaVencida(agora);
    if (proxima.isEmpty()) {
      return false;
    }
    Notificacao notificacao = proxima.get();
    try {
      email.enviar(emailDe(notificacao));
      notificacoes.atualizar(notificacao.registrarEnvio(agora));
      LOG.info("Receipt of order {} sent to the buyer", notificacao.pedidoId());
    } catch (RuntimeException e) {
      Notificacao falha = notificacao.registrarFalha(e.toString(), agora, politica);
      notificacoes.atualizar(falha);
      if (falha.estado() == EstadoNotificacao.FALHA) {
        LOG.error(
            "Receipt of order {} given up after {} attempts: {}",
            falha.pedidoId(),
            falha.tentativas(),
            falha.ultimoErro());
      } else {
        LOG.warn(
            "Receipt of order {} not sent (attempt {}), next at {}: {}",
            falha.pedidoId(),
            falha.tentativas(),
            falha.proximaTentativaEm(),
            falha.ultimoErro());
      }
    }
    return true;
  }

  private EmailSender.Email emailDe(Notificacao notificacao) {
    List<Ingresso> doPedido = ingressos.listarPorPedido(notificacao.pedidoId());
    if (doPedido.isEmpty()) {
      throw new IllegalStateException("order " + notificacao.pedidoId() + " has no tickets");
    }
    Comprovante comprovante = Comprovante.de(doPedido);
    List<EmailSender.Anexo> anexos =
        comprovante.ingressos().stream()
            .map(
                ingresso ->
                    new EmailSender.Anexo(
                        Comprovante.nomeAnexo(ingresso), pdfs.read(ingresso.pdfRef())))
            .toList();
    return new EmailSender.Email(
        notificacao.destinatario(),
        comprovante.assunto(),
        comprovante.texto(),
        comprovante.html(),
        anexos);
  }
}
