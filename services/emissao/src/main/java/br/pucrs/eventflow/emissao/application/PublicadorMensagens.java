package br.pucrs.eventflow.emissao.application;

/** Sends outbox rows to the message broker. */
public interface PublicadorMensagens {

  /** Publishes the message and returns only after the broker confirmed it; throws otherwise. */
  void publicar(MensagemOutbox mensagem);
}
