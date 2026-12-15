package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.application.LoteRepository.LoteComSetor;
import br.pucrs.eventflow.inventario.application.LoteRepository.SetorDoLote;
import br.pucrs.eventflow.inventario.domain.ConflitoDeLoteException;
import br.pucrs.eventflow.inventario.domain.DadosLote;
import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.Evento;
import br.pucrs.eventflow.inventario.domain.Lote;
import br.pucrs.eventflow.inventario.domain.LoteInvalidoException;
import br.pucrs.eventflow.inventario.domain.LoteVigente;
import br.pucrs.eventflow.inventario.domain.RegrasDeLote;
import br.pucrs.eventflow.inventario.domain.SituacaoLote;
import br.pucrs.eventflow.inventario.domain.TransicaoInvalidaException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lots of an event, always on behalf of the organizer that owns it. */
@Service
public class LoteService {

  /** A lot as listed: with its sector name and situation. */
  public record LoteListado(Lote lote, String setorNome, SituacaoLote situacao) {}

  private final EventoRepository eventos;
  private final LoteRepository lotes;
  private final Clock clock;
  private final CatalogoInvalidador catalogo;

  /** Creates the use cases over their ports. */
  public LoteService(
      EventoRepository eventos, LoteRepository lotes, Clock clock, CatalogoInvalidador catalogo) {
    this.eventos = eventos;
    this.lotes = lotes;
    this.clock = clock;
    this.catalogo = catalogo;
  }

  /** Creates a lot in a sector of the event. */
  @Transactional
  public LoteListado criar(UUID organizador, UUID eventoId, DadosLote dados) {
    editavel(doDono(organizador, eventoId));
    if (dados.setorId() == null) {
      throw new LoteInvalidoException(List.of("O setor é obrigatório."));
    }
    SetorDoLote setor = setorDoEvento(eventoId, dados.setorId());
    RegrasDeLote.validar(dados, setor.capacidade(), lotes.lotesDoSetor(setor.id()));
    Lote novo = Lote.novo(dados);
    lotes.inserir(novo);
    lotes.reordenar(setor.id());
    catalogo.invalidar();
    return listado(eventoId, novo.id());
  }

  /** Changes a lot that has no sales; the sector cannot change. */
  @Transactional
  public LoteListado alterar(UUID organizador, UUID eventoId, UUID loteId, DadosLote dados) {
    editavel(doDono(organizador, eventoId));
    LoteComSetor atual =
        lotes.buscar(eventoId, loteId).orElseThrow(EventoNaoEncontradoException::new);
    if (dados.setorId() != null && !dados.setorId().equals(atual.lote().setorId())) {
      throw new LoteInvalidoException(List.of("O setor de um lote não pode ser alterado."));
    }
    SetorDoLote setor = setorDoEvento(eventoId, atual.lote().setorId());
    Lote bloqueado =
        lotes.buscar(eventoId, loteId).orElseThrow(EventoNaoEncontradoException::new).lote();
    if (!bloqueado.semVendas()) {
      throw new ConflitoDeLoteException(ConflitoDeLoteException.Codigo.LOTE_COM_VENDAS);
    }
    DadosLote comSetor =
        new DadosLote(
            setor.id(),
            dados.nome(),
            dados.preco(),
            dados.quantidade(),
            dados.inicioVenda(),
            dados.fimVenda());
    List<Lote> outros =
        lotes.lotesDoSetor(setor.id()).stream().filter(l -> !l.id().equals(loteId)).toList();
    RegrasDeLote.validar(comSetor, setor.capacidade(), outros);
    lotes.atualizar(bloqueado.com(comSetor));
    lotes.reordenar(setor.id());
    catalogo.invalidar();
    return listado(eventoId, loteId);
  }

  /** Removes a lot that has no sales. */
  @Transactional
  public void remover(UUID organizador, UUID eventoId, UUID loteId) {
    editavel(doDono(organizador, eventoId));
    LoteComSetor atual =
        lotes.buscar(eventoId, loteId).orElseThrow(EventoNaoEncontradoException::new);
    setorDoEvento(eventoId, atual.lote().setorId());
    Lote lote =
        lotes.buscar(eventoId, loteId).orElseThrow(EventoNaoEncontradoException::new).lote();
    if (!lote.semVendas()) {
      throw new ConflitoDeLoteException(ConflitoDeLoteException.Codigo.LOTE_COM_VENDAS);
    }
    lotes.remover(loteId);
    lotes.reordenar(lote.setorId());
    catalogo.invalidar();
  }

  /** Lists the lots of the event with the situation of each, in any state of the event. */
  @Transactional(readOnly = true)
  public List<LoteListado> listar(UUID organizador, UUID eventoId) {
    doDono(organizador, eventoId);
    return listarSituacoes(lotes.listarDoEvento(eventoId));
  }

  private List<LoteListado> listarSituacoes(List<LoteComSetor> todos) {
    Instant agora = clock.instant();
    Map<UUID, List<Lote>> porSetor = new HashMap<>();
    todos.forEach(
        l -> porSetor.computeIfAbsent(l.lote().setorId(), k -> new ArrayList<>()).add(l.lote()));
    Map<UUID, Optional<Lote>> vigentes = new HashMap<>();
    porSetor.forEach((setor, ls) -> vigentes.put(setor, LoteVigente.de(ls, agora)));
    return todos.stream()
        .map(
            l ->
                new LoteListado(
                    l.lote(),
                    l.setorNome(),
                    LoteVigente.situacao(l.lote(), vigentes.get(l.lote().setorId()), agora)))
        .toList();
  }

  private LoteListado listado(UUID eventoId, UUID loteId) {
    UUID setorId = lotes.buscar(eventoId, loteId).orElseThrow().lote().setorId();
    return listarSituacoes(lotes.listarDoEvento(eventoId)).stream()
        .filter(l -> l.lote().id().equals(loteId))
        .findFirst()
        .orElseThrow(() -> new IllegalStateException("lot vanished from sector " + setorId));
  }

  private SetorDoLote setorDoEvento(UUID eventoId, UUID setorId) {
    return lotes
        .bloquearSetor(eventoId, setorId)
        .orElseThrow(
            () -> new LoteInvalidoException(List.of("O setor não pertence a este evento.")));
  }

  private static void editavel(Evento evento) {
    if (evento.estado() == EstadoEvento.ENCERRADO || evento.estado() == EstadoEvento.CANCELADO) {
      throw new TransicaoInvalidaException("change the lots of", evento.estado());
    }
  }

  private Evento doDono(UUID organizador, UUID id) {
    return eventos
        .buscar(id)
        .filter(e -> e.organizadorUsuarioId().equals(organizador))
        .orElseThrow(EventoNaoEncontradoException::new);
  }
}
