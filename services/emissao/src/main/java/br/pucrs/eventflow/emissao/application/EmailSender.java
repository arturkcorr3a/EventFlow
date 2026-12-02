package br.pucrs.eventflow.emissao.application;

import java.util.List;
import java.util.Objects;

/** Sends an e-mail through the configured server (US-36, design D5). */
public interface EmailSender {

  /**
   * Sends the e-mail and returns only after the server accepted it.
   *
   * @throws RuntimeException when the server is unreachable or refuses it
   */
  void enviar(Email email);

  /** An e-mail with a plain text and an HTML body and its attachments. */
  record Email(String destinatario, String assunto, String texto, String html, List<Anexo> anexos) {

    /** Requires every field. */
    public Email {
      Objects.requireNonNull(destinatario, "destinatario");
      Objects.requireNonNull(assunto, "assunto");
      Objects.requireNonNull(texto, "texto");
      Objects.requireNonNull(html, "html");
      anexos = List.copyOf(anexos);
    }
  }

  /** A PDF attached to the e-mail. */
  record Anexo(String nome, byte[] conteudo) {

    /** Requires the name and the content. */
    public Anexo {
      Objects.requireNonNull(nome, "nome");
      Objects.requireNonNull(conteudo, "conteudo");
    }
  }
}
