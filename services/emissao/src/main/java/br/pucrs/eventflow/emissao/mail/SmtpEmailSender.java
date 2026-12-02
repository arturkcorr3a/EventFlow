package br.pucrs.eventflow.emissao.mail;

import br.pucrs.eventflow.emissao.application.EmailSender;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Sends e-mails through the SMTP server of {@code SMTP_HOST} and {@code SMTP_PORT} (US-36, design
 * D5): a multipart message with a plain text and an HTML body and the PDFs attached.
 */
@Component
class SmtpEmailSender implements EmailSender {

  static final String PDF = "application/pdf";

  private final JavaMailSender mail;
  private final String remetente;

  SmtpEmailSender(
      JavaMailSender mail, @Value("${emissao.notificacao.remetente}") String remetente) {
    this.mail = mail;
    this.remetente = remetente;
  }

  @Override
  public void enviar(Email email) {
    try {
      MimeMessage message = mail.createMimeMessage();
      MimeMessageHelper helper =
          new MimeMessageHelper(
              message,
              MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED,
              StandardCharsets.UTF_8.name());
      helper.setFrom(remetente);
      helper.setTo(email.destinatario());
      helper.setSubject(email.assunto());
      helper.setText(email.texto(), email.html());
      for (Anexo anexo : email.anexos()) {
        helper.addAttachment(anexo.nome(), new ByteArrayResource(anexo.conteudo()), PDF);
      }
      mail.send(message);
    } catch (MessagingException e) {
      throw new IllegalStateException("Could not build the e-mail: " + e.getMessage(), e);
    } catch (MailException e) {
      throw new IllegalStateException("E-mail server refused or unreachable: " + e.getMessage(), e);
    }
  }
}
