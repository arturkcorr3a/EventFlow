package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.EventoResumo;
import br.pucrs.eventflow.telemetria.domain.IncrementoMetrica;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.OcupacaoSetor;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Port for atomic window aggregation updates and historical metric queries (US-42, US-43). */
public interface MetricasRepository {

  /** Lists all events belonging to the given Organizador ordered by name. */
  List<EventoResumo> listarEventosDoOrganizador(UUID organizadorUsuarioId);

  /** Returns the event summary only if it belongs to the given Organizador. */
  Optional<EventoResumo> buscarEventoDoOrganizador(UUID eventoId, UUID organizadorUsuarioId);

  /** Atomically increments counters for an event's 1-minute window. */
  void incrementarJanela(UUID eventoId, Instant janelaInicio, IncrementoMetrica delta);

  /** Atomically increments sold places for a sector's 1-minute window. */
  void incrementarSetor(UUID eventoId, UUID setorId, Instant janelaInicio, int lugaresVendidos);

  /** Returns the current persisted snapshot of a single 1-minute window. */
  Optional<MetricaJanela> buscarJanela(UUID eventoId, Instant janelaInicio);

  /**
   * Lists 1-minute windows for an event ordered by {@code janelaInicio} ascending. Optional bounds
   * {@code de} (inclusive) and {@code ate} (exclusive) filter the period when non-null.
   */
  List<MetricaJanela> listarJanelas(UUID eventoId, Instant de, Instant ate);

  /** Returns accumulated occupancy per sector for an event. */
  List<OcupacaoSetor> listarOcupacaoSetores(UUID eventoId);
}
