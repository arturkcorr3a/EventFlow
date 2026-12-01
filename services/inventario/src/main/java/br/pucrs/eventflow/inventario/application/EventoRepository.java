package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.Evento;
import java.util.Optional;
import java.util.UUID;

/** Storage of events. */
public interface EventoRepository {

  /** Stores a new event. */
  void inserir(Evento evento);

  /** Finds an event by id, whoever owns it. */
  Optional<Evento> buscar(UUID id);

  /** Overwrites the editable fields and the image of an event. */
  void atualizar(Evento evento);

  /** Changes the state only if the event is still in {@code de}; false when it is not. */
  boolean mudarEstado(UUID id, EstadoEvento de, EstadoEvento para);

  /** Events of one organizer in any state, most recent first (0-based page). */
  Pagina<Evento> listarDoOrganizador(UUID organizadorUsuarioId, int pagina, int tamanho);

  /** Published events only, by date, soonest first (0-based page). */
  Pagina<Evento> listarPublicados(int pagina, int tamanho);
}
