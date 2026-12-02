package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.ItemNavegacao;
import br.pucrs.eventflow.telemetria.domain.LoteNavegacao;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Receives validated navigation batches and dispatches each event to the messaging port. */
@Service
public class ColetaNavegacaoService {

  private final PublicadorNavegacao publicador;
  private final Clock clock;

  /** Creates the navigation collection use case. */
  public ColetaNavegacaoService(PublicadorNavegacao publicador, Clock clock) {
    this.publicador = publicador;
    this.clock = clock;
  }

  /** Returns the current UTC instant used when a client omits {@code ocorridoEm}. */
  public Instant agora() {
    return clock.instant();
  }

  /** Generates a unique eventId per item and dispatches all events in the batch. */
  public void coletar(LoteNavegacao lote) {
    for (ItemNavegacao item : lote.itens()) {
      EventoNavegacao evento =
          new EventoNavegacao(
              UUID.randomUUID(),
              item.eventoId(),
              lote.sessaoId(),
              lote.clienteId(),
              item.tipo(),
              item.setorId(),
              item.ocorridoEm());
      publicador.publicar(evento);
    }
  }
}
