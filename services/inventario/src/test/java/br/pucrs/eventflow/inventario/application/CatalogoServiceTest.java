package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.inventario.application.CatalogoRepository.SetorComLivres;
import br.pucrs.eventflow.inventario.domain.Lote;
import br.pucrs.eventflow.inventario.domain.TipoSetor;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CatalogoServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

  /** In-memory cache; {@code broken} makes every call fail, like an unreachable Redis. */
  static class FakeCache implements CatalogoCache {
    final Map<String, String> data = new HashMap<>();
    long version = 0;
    boolean broken = false;

    @Override
    public long versao() {
      check();
      return version;
    }

    @Override
    public Optional<String> ler(String chave) {
      check();
      return Optional.ofNullable(data.get(chave));
    }

    @Override
    public void gravar(String chave, String valor, Duration ttl) {
      check();
      data.put(chave, valor);
    }

    private void check() {
      if (broken) {
        throw new IllegalStateException("redis down");
      }
    }
  }

  @Mock CatalogoRepository repo;

  FakeCache cache = new FakeCache();
  CatalogoService service;

  @BeforeEach
  void setUp() {
    service =
        new CatalogoService(
            repo, cache, JsonMapper.builder().build(), Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private static EventoNoCatalogo event(UUID id) {
    return new EventoNoCatalogo(
        id, "Show", "d", "MUSICA", NOW.plusSeconds(9999), "Arena", "POA", null, NOW);
  }

  private static Lote lot(UUID setor, int left, int fromH, int toH) {
    return new Lote(
        UUID.randomUUID(),
        setor,
        "L",
        1,
        new BigDecimal("50.00"),
        100,
        left,
        NOW.plusSeconds(fromH * 3600L),
        NOW.plusSeconds(toH * 3600L));
  }

  @Test
  void secondListIsServedFromTheCache() {
    when(repo.buscar(
            any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
        .thenReturn(new Pagina<>(List.of(event(UUID.randomUUID())), 1, 0, 20));
    FiltroCatalogo f = new FiltroCatalogo("rock", null, null, null, null);

    Pagina<EventoNoCatalogo> first = service.listar(f, 0, 20);
    Pagina<EventoNoCatalogo> second = service.listar(f, 0, 20);

    assertThat(second).isEqualTo(first);
    verify(repo, times(1))
        .buscar(
            any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
  }

  @Test
  void differentFiltersAndPagesHaveTheirOwnEntries() {
    when(repo.buscar(
            any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
        .thenReturn(new Pagina<>(List.of(), 0, 0, 20));

    service.listar(new FiltroCatalogo("rock", null, null, null, null), 0, 20);
    service.listar(new FiltroCatalogo("jazz", null, null, null, null), 0, 20);
    service.listar(new FiltroCatalogo("rock", null, null, null, null), 1, 20);
    service.listar(
        new FiltroCatalogo("  ROCK ", null, null, null, null), 0, 20); // same as the first

    verify(repo, times(3))
        .buscar(
            any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
  }

  @Test
  void newVersionMakesOldEntriesUnreachable() {
    when(repo.buscar(
            any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
        .thenReturn(new Pagina<>(List.of(), 0, 0, 20));
    FiltroCatalogo f = new FiltroCatalogo(null, null, null, null, null);

    service.listar(f, 0, 20);
    cache.version++;
    service.listar(f, 0, 20);

    verify(repo, times(2))
        .buscar(
            any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
  }

  @Test
  void brokenCacheMeansAnswerFromTheDatabase() {
    cache.broken = true;
    when(repo.buscar(
            any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
        .thenReturn(new Pagina<>(List.of(event(UUID.randomUUID())), 1, 0, 20));

    Pagina<EventoNoCatalogo> page =
        service.listar(new FiltroCatalogo(null, null, null, null, null), 0, 20);

    assertThat(page.itens()).hasSize(1);
    assertThat(cache.data).isEmpty();
  }

  @Test
  void unknownEventsAreCachedAsNotFound() {
    UUID id = UUID.randomUUID();
    when(repo.evento(id)).thenReturn(Optional.empty());

    assertThat(service.detalhe(id)).isEmpty();
    assertThat(service.detalhe(id)).isEmpty();

    verify(repo, times(1)).evento(id);
  }

  @Test
  void detailShowsTheLotOnSaleAndAvailabilityPerSector() {
    UUID id = UUID.randomUUID();
    UUID pista = UUID.randomUUID();
    UUID plateia = UUID.randomUUID();
    UUID vazio = UUID.randomUUID();
    UUID cheio = UUID.randomUUID();
    when(repo.evento(id)).thenReturn(Optional.of(event(id)));
    when(repo.setores(id))
        .thenReturn(
            List.of(
                new SetorComLivres(pista, "Pista", TipoSetor.PISTA, 500, null),
                new SetorComLivres(plateia, "Plateia", TipoSetor.NUMERADO, 10, 10),
                new SetorComLivres(vazio, "Sem lote", TipoSetor.PISTA, 10, null),
                new SetorComLivres(cheio, "Lotado", TipoSetor.NUMERADO, 10, 0)));
    when(repo.lotes(id))
        .thenReturn(
            List.of(lot(pista, 80, -1, 10), lot(plateia, 5, -1, 10), lot(cheio, 5, -1, 10)));

    DetalheEvento detalhe = service.detalhe(id).orElseThrow();

    SetorNoCatalogo p = detalhe.setores().get(0);
    assertThat(p.loteVigente().preco()).isEqualByComparingTo("50.00");
    assertThat(p.loteVigente().quantidadeDisponivel()).isEqualTo(80);
    assertThat(p.disponivel()).isTrue();
    assertThat(p.assentosLivres()).isNull();
    assertThat(detalhe.setores().get(1).disponivel()).isTrue();
    assertThat(detalhe.setores().get(2).loteVigente()).isNull();
    assertThat(detalhe.setores().get(2).disponivel()).isFalse();
    assertThat(detalhe.setores().get(3).assentosLivres()).isZero();
    assertThat(detalhe.setores().get(3).disponivel()).isFalse();
  }

  @Test
  void soldOutLotMeansNotAvailable() {
    UUID id = UUID.randomUUID();
    UUID pista = UUID.randomUUID();
    when(repo.evento(id)).thenReturn(Optional.of(event(id)));
    when(repo.setores(id))
        .thenReturn(List.of(new SetorComLivres(pista, "Pista", TipoSetor.PISTA, 10, null)));
    when(repo.lotes(id)).thenReturn(List.of(lot(pista, 0, -1, 10)));

    SetorNoCatalogo setor = service.detalhe(id).orElseThrow().setores().get(0);

    assertThat(setor.loteVigente()).isNull();
    assertThat(setor.disponivel()).isFalse();
  }
}
