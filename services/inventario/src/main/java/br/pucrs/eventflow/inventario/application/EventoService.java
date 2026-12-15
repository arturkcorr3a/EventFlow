package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.domain.Composicao;
import br.pucrs.eventflow.inventario.domain.DadosEvento;
import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.Evento;
import br.pucrs.eventflow.inventario.domain.TipoImagem;
import br.pucrs.eventflow.inventario.domain.TransicaoInvalidaException;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Use cases of the event life cycle, always on behalf of the organizer that owns the event. */
@Service
public class EventoService {

  /** Largest accepted image, in bytes (2 MiB). */
  public static final int MAX_IMAGEM_BYTES = 2 * 1024 * 1024;

  static final String IMAGENS_PREFIXO = "/api/inventario/imagens/";

  private final EventoRepository eventos;
  private final ComposicaoEvento composicao;
  private final OutboxRepository outbox;
  private final ArmazenamentoImagem imagens;
  private final Clock clock;
  private final CatalogoInvalidador catalogo;

  /** Creates the use cases over their ports. */
  public EventoService(
      EventoRepository eventos,
      ComposicaoEvento composicao,
      OutboxRepository outbox,
      ArmazenamentoImagem imagens,
      Clock clock,
      CatalogoInvalidador catalogo) {
    this.eventos = eventos;
    this.composicao = composicao;
    this.outbox = outbox;
    this.imagens = imagens;
    this.clock = clock;
    this.catalogo = catalogo;
  }

  /** Creates a draft owned by the organizer. */
  public Evento criar(UUID organizador, DadosEvento dados) {
    Evento evento = Evento.criar(organizador, dados, clock.instant());
    eventos.inserir(evento);
    return evento;
  }

  /** Replaces the fields of a draft. */
  public Evento alterar(UUID organizador, UUID id, DadosEvento dados) {
    Evento alterado = doDono(organizador, id).alterar(dados);
    eventos.atualizar(alterado);
    return alterado;
  }

  /** Returns an event of the organizer. */
  public Evento consultar(UUID organizador, UUID id) {
    return doDono(organizador, id);
  }

  /** Lists the events of the organizer (0-based page). */
  public Pagina<Evento> listar(UUID organizador, int pagina, int tamanho) {
    return eventos.listarDoOrganizador(organizador, pagina, tamanho);
  }

  /**
   * Publishes a draft: changes the state and writes {@code event.published} to the outbox in the
   * same transaction.
   */
  @Transactional
  public Evento publicar(UUID organizador, UUID id) {
    Evento evento = doDono(organizador, id);
    Instant agora = clock.instant();
    Composicao atual = composicao.de(id);
    Evento publicado = evento.publicar(atual, agora);
    mudarEstado(evento, EstadoEvento.PUBLICADO, "publish");
    outbox.registrar(
        new NovaMensagem("EVENTO", id, "event.published", payloadPublicacao(publicado, atual)),
        agora);
    catalogo.invalidar();
    return publicado;
  }

  /** Closes a published event. */
  @Transactional
  public Evento encerrar(UUID organizador, UUID id) {
    Evento evento = doDono(organizador, id);
    Evento novo = evento.encerrar();
    mudarEstado(evento, EstadoEvento.ENCERRADO, "close");
    catalogo.invalidar();
    return novo;
  }

  /** Cancels a draft or a published event. */
  @Transactional
  public Evento cancelar(UUID organizador, UUID id) {
    Evento evento = doDono(organizador, id);
    Evento novo = evento.cancelar();
    mudarEstado(evento, EstadoEvento.CANCELADO, "cancel");
    catalogo.invalidar();
    return novo;
  }

  /** Stores the image of a draft, replacing the previous one. */
  public Evento enviarImagem(UUID organizador, UUID id, byte[] conteudo) {
    Evento evento = doDono(organizador, id);
    evento.comImagem("check"); // refuses non-drafts before touching the disk
    if (conteudo.length > MAX_IMAGEM_BYTES) {
      throw new ImagemRejeitadaException(ImagemRejeitadaException.Motivo.TAMANHO_EXCEDIDO);
    }
    TipoImagem tipo =
        TipoImagem.detectar(conteudo)
            .orElseThrow(
                () ->
                    new ImagemRejeitadaException(
                        ImagemRejeitadaException.Motivo.TIPO_NAO_SUPORTADO));
    String nome = imagens.salvar(conteudo, tipo);
    Evento atualizado = evento.comImagem(IMAGENS_PREFIXO + nome);
    try {
      eventos.atualizar(atualizado);
    } catch (RuntimeException e) {
      imagens.remover(nome);
      throw e;
    }
    if (evento.imagemUrl() != null) {
      imagens.remover(evento.imagemUrl().substring(IMAGENS_PREFIXO.length()));
    }
    return atualizado;
  }

  /** Reads a stored image for public delivery. */
  public Optional<ImagemLida> lerImagem(String nome) {
    int ponto = nome.lastIndexOf('.');
    if (ponto < 0) {
      return Optional.empty();
    }
    Optional<TipoImagem> tipo = TipoImagem.deExtensao(nome.substring(ponto + 1));
    if (tipo.isEmpty()) {
      return Optional.empty();
    }
    return imagens.ler(nome).map(c -> new ImagemLida(c, tipo.get()));
  }

  private Evento doDono(UUID organizador, UUID id) {
    return eventos
        .buscar(id)
        .filter(e -> e.organizadorUsuarioId().equals(organizador))
        .orElseThrow(EventoNaoEncontradoException::new);
  }

  /** Conditional update; a concurrent change that got there first makes this one fail. */
  private void mudarEstado(Evento antes, EstadoEvento para, String operacao) {
    if (!eventos.mudarEstado(antes.id(), antes.estado(), para)) {
      throw new TransicaoInvalidaException(operacao, antes.estado());
    }
  }

  private static Map<String, Object> payloadPublicacao(Evento e, Composicao c) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("eventoId", e.id().toString());
    payload.put("organizadorUsuarioId", e.organizadorUsuarioId().toString());
    payload.put("nome", e.dados().nome());
    payload.put("dataHora", e.dados().dataHora().toString());
    payload.put("local", e.dados().local());
    List<Map<String, Object>> setores =
        c.setores().stream()
            .map(
                s -> {
                  Map<String, Object> m = new LinkedHashMap<>();
                  m.put("setorId", s.setorId().toString());
                  m.put("nome", s.nome());
                  m.put("tipo", s.tipo());
                  m.put("capacidade", s.capacidade());
                  return m;
                })
            .toList();
    payload.put("setores", setores);
    return payload;
  }
}
