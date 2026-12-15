package br.pucrs.eventflow.inventario.application;

import br.pucrs.eventflow.inventario.application.CatalogoRepository.SetorComLivres;
import br.pucrs.eventflow.inventario.application.SetorNoCatalogo.LoteNoCatalogo;
import br.pucrs.eventflow.inventario.domain.Lote;
import br.pucrs.eventflow.inventario.domain.LoteVigente;
import br.pucrs.eventflow.inventario.domain.TipoSetor;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Public reads of the catalog, served from the cache when possible. The cache is an accelerator: if
 * it fails, the answer comes from the database.
 */
@Service
public class CatalogoService {

  static final Duration TTL_LISTA = Duration.ofSeconds(60);
  static final Duration TTL_DETALHE = Duration.ofSeconds(30);
  private static final String NAO_ENCONTRADO = "null";

  private static final Logger LOG = LoggerFactory.getLogger(CatalogoService.class);

  private final CatalogoRepository repositorio;
  private final CatalogoCache cache;
  private final JsonMapper json;
  private final Clock clock;

  /** Creates the read use cases over the queries, the cache and the clock. */
  public CatalogoService(
      CatalogoRepository repositorio, CatalogoCache cache, JsonMapper json, Clock clock) {
    this.repositorio = repositorio;
    this.cache = cache;
    this.json = json;
    this.clock = clock;
  }

  /** Published events matching the filters (0-based page). */
  public Pagina<EventoNoCatalogo> listar(FiltroCatalogo filtro, int pagina, int tamanho) {
    String chave = "lista:" + hash(filtro.canonico() + "|" + pagina + "|" + tamanho);
    return cacheado(
        chave,
        TTL_LISTA,
        new TypeReference<Pagina<EventoNoCatalogo>>() {},
        () -> repositorio.buscar(filtro, pagina, tamanho));
  }

  /** The page of a published event; empty for any other event. */
  public Optional<DetalheEvento> detalhe(UUID eventoId) {
    DetalheEvento detalhe =
        cacheado(
            "evento:" + eventoId,
            TTL_DETALHE,
            new TypeReference<DetalheEvento>() {},
            () -> montar(eventoId));
    return Optional.ofNullable(detalhe);
  }

  private DetalheEvento montar(UUID eventoId) {
    Optional<EventoNoCatalogo> evento = repositorio.evento(eventoId);
    if (evento.isEmpty()) {
      return null;
    }
    Map<UUID, List<Lote>> lotesPorSetor = new HashMap<>();
    repositorio
        .lotes(eventoId)
        .forEach(l -> lotesPorSetor.computeIfAbsent(l.setorId(), k -> new ArrayList<>()).add(l));
    List<SetorNoCatalogo> setores =
        repositorio.setores(eventoId).stream()
            .map(s -> setor(s, lotesPorSetor.getOrDefault(s.id(), List.of())))
            .toList();
    return new DetalheEvento(evento.get(), setores);
  }

  private SetorNoCatalogo setor(SetorComLivres s, List<Lote> lotes) {
    Optional<Lote> vigente = LoteVigente.de(lotes, clock.instant());
    LoteNoCatalogo lote =
        vigente
            .map(
                l ->
                    new LoteNoCatalogo(
                        l.id(),
                        l.nome(),
                        l.preco(),
                        l.quantidadeDisponivel(),
                        l.inicioVenda(),
                        l.fimVenda()))
            .orElse(null);
    boolean temLivres =
        s.tipo() == TipoSetor.PISTA || (s.assentosLivres() != null && s.assentosLivres() > 0);
    boolean disponivel = lote != null && lote.quantidadeDisponivel() > 0 && temLivres;
    return new SetorNoCatalogo(
        s.id(), s.nome(), s.tipo().name(), s.capacidade(), s.assentosLivres(), lote, disponivel);
  }

  /** Reads through the cache; a cache failure is a miss, and nothing is written when it fails. */
  private <T> T cacheado(String chave, Duration ttl, TypeReference<T> tipo, Supplier<T> consulta) {
    String chaveCompleta = null;
    try {
      chaveCompleta = "inventario:catalogo:v" + cache.versao() + ":" + chave;
      Optional<String> guardado = cache.ler(chaveCompleta);
      if (guardado.isPresent()) {
        return NAO_ENCONTRADO.equals(guardado.get()) ? null : json.readValue(guardado.get(), tipo);
      }
    } catch (RuntimeException e) {
      LOG.warn("Catalog cache read failed, answering from the database: {}", e.toString());
      chaveCompleta = null;
    }
    T resultado = consulta.get();
    if (chaveCompleta != null) {
      try {
        cache.gravar(
            chaveCompleta,
            resultado == null ? NAO_ENCONTRADO : json.writeValueAsString(resultado),
            ttl);
      } catch (RuntimeException e) {
        LOG.warn("Catalog cache write failed: {}", e.toString());
      }
    }
    return resultado;
  }

  private static String hash(String texto) {
    return UUID.nameUUIDFromBytes(texto.getBytes(java.nio.charset.StandardCharsets.UTF_8))
        .toString();
  }
}
