package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.EventoResumo;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.MetricasAcumuladas;
import br.pucrs.eventflow.telemetria.domain.PainelOrganizador;
import br.pucrs.eventflow.telemetria.domain.TelemetriaInvalidaException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Organizer-scoped dashboard queries enforcing strict event ownership (US-43.1). */
@Service
public class PainelOrganizadorService {

  private final MetricasRepository repositorio;

  /** Creates the organizer dashboard query service. */
  public PainelOrganizadorService(MetricasRepository repositorio) {
    this.repositorio = repositorio;
  }

  /** Lists only the events owned by {@code organizadorUsuarioId}. */
  public List<EventoResumo> listarEventos(UUID organizadorUsuarioId) {
    return repositorio.listarEventosDoOrganizador(organizadorUsuarioId);
  }

  /** Returns {@code true} only if the event exists and is owned by {@code organizadorUsuarioId}. */
  public boolean pertenceAoOrganizador(UUID eventoId, UUID organizadorUsuarioId) {
    return repositorio.buscarEventoDoOrganizador(eventoId, organizadorUsuarioId).isPresent();
  }

  /**
   * Returns accumulated metrics and the 1-minute window series for an event owned by the caller.
   * Returns empty when the event does not exist or belongs to another organizer.
   */
  public Optional<PainelOrganizador> consultarPainel(
      UUID eventoId, UUID organizadorUsuarioId, Instant de, Instant ate) {
    if (de != null && ate != null && de.isAfter(ate)) {
      throw new TelemetriaInvalidaException("de must not be after ate");
    }
    return repositorio
        .buscarEventoDoOrganizador(eventoId, organizadorUsuarioId)
        .map(
            evento -> {
              List<MetricaJanela> todas = repositorio.listarJanelas(eventoId, null, null);
              MetricasAcumuladas acumulado =
                  MetricasAcumuladas.de(
                      eventoId, todas, repositorio.listarOcupacaoSetores(eventoId));
              List<MetricaJanela> serie =
                  (de == null && ate == null)
                      ? todas
                      : repositorio.listarJanelas(eventoId, de, ate);
              return new PainelOrganizador(evento.eventoId(), evento.nome(), acumulado, serie);
            });
  }
}
