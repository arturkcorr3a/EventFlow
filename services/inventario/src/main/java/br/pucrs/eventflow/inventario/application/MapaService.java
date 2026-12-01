package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.AssentoEmUsoException;
import br.pucrs.eventflow.inventario.domain.ConflitoDeLoteException;
import br.pucrs.eventflow.inventario.domain.DefinicaoSetor;
import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.Evento;
import br.pucrs.eventflow.inventario.domain.Mapa;
import br.pucrs.eventflow.inventario.domain.MapaAtual;
import br.pucrs.eventflow.inventario.domain.TransicaoInvalidaException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Defines and reads the seat map of an event, on behalf of its organizer. */
@Service
public class MapaService {

  private final EventoRepository eventos;
  private final MapaRepository mapas;
  private final LoteRepository lotes;
  private final CatalogoInvalidador catalogo;
  private final Clock clock;

  /** Creates the use cases over their ports. */
  public MapaService(
      EventoRepository eventos,
      MapaRepository mapas,
      LoteRepository lotes,
      Clock clock,
      CatalogoInvalidador catalogo) {
    this.eventos = eventos;
    this.mapas = mapas;
    this.lotes = lotes;
    this.catalogo = catalogo;
    this.clock = clock;
  }

  /**
   * Replaces the map of the event. Once sales are open (the event is published or the opening date
   * has passed) seats that are reserved or sold cannot disappear.
   */
  @Transactional
  public List<SetorDoMapa> definir(UUID organizador, UUID eventoId, List<DefinicaoSetor> setores) {
    Evento evento = doDono(organizador, eventoId);
    if (evento.estado() == EstadoEvento.ENCERRADO || evento.estado() == EstadoEvento.CANCELADO) {
      throw new TransicaoInvalidaException("change the map of", evento.estado());
    }
    Mapa novo = Mapa.de(setores);
    MapaAtual atual = mapas.carregarBloqueando(eventoId);
    boolean vendasAbertas =
        evento.estado() == EstadoEvento.PUBLICADO
            || !clock.instant().isBefore(evento.dados().aberturaVendasEm());
    if (vendasAbertas) {
      List<String> emUso = novo.assentosEmUsoQueSairiam(atual);
      if (!emUso.isEmpty()) {
        throw new AssentoEmUsoException(emUso);
      }
    }
    respeitarLotes(eventoId, atual, novo);
    mapas.aplicar(eventoId, atual, novo);
    catalogo.invalidar();
    return mapas.resumo(eventoId);
  }

  /** Reads the map of an event of the organizer, in any state. */
  @Transactional(readOnly = true)
  public List<SetorDoMapa> consultar(UUID organizador, UUID eventoId) {
    doDono(organizador, eventoId);
    return mapas.resumo(eventoId);
  }

  /** A sector with lots cannot disappear, nor shrink below the sum of its lots. */
  private void respeitarLotes(UUID eventoId, MapaAtual atual, Mapa novo) {
    Map<UUID, Integer> somas = lotes.somaPorSetor(eventoId);
    for (MapaAtual.Setor setor : atual.setores()) {
      int soma = somas.getOrDefault(setor.id(), 0);
      if (soma == 0) {
        continue;
      }
      Mapa.SetorMapa depois =
          novo.setores().stream()
              .filter(s -> s.nome().equals(setor.nome()))
              .findFirst()
              .orElse(null);
      if (depois == null || depois.tipo() != setor.tipo()) {
        throw new ConflitoDeLoteException(ConflitoDeLoteException.Codigo.SETOR_COM_LOTES);
      }
      if (depois.capacidade() < soma) {
        throw new ConflitoDeLoteException(
            ConflitoDeLoteException.Codigo.CAPACIDADE_ABAIXO_DOS_LOTES);
      }
    }
  }

  private Evento doDono(UUID organizador, UUID id) {
    return eventos
        .buscar(id)
        .filter(e -> e.organizadorUsuarioId().equals(organizador))
        .orElseThrow(EventoNaoEncontradoException::new);
  }
}
