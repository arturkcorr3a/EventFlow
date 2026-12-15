package br.pucrs.eventflow.inventario.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.inventario.domain.Composicao;
import br.pucrs.eventflow.inventario.domain.DadosEvento;
import br.pucrs.eventflow.inventario.domain.EstadoEvento;
import br.pucrs.eventflow.inventario.domain.Evento;
import br.pucrs.eventflow.inventario.domain.PublicacaoNegadaException;
import br.pucrs.eventflow.inventario.domain.SetorResumo;
import br.pucrs.eventflow.inventario.domain.TipoImagem;
import br.pucrs.eventflow.inventario.domain.TransicaoInvalidaException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EventoServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
  private static final UUID OWNER = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();

  @Mock EventoRepository eventos;
  @Mock ComposicaoEvento composicao;
  @Mock OutboxRepository outbox;
  @Mock ArmazenamentoImagem imagens;
  @Mock CatalogoInvalidador catalogo;

  EventoService service;

  @BeforeEach
  void setUp() {
    service =
        new EventoService(
            eventos, composicao, outbox, imagens, Clock.fixed(NOW, ZoneOffset.UTC), catalogo);
  }

  private static DadosEvento dados() {
    return new DadosEvento(
        "Show", "d", "MUSICA", NOW.plusSeconds(9_000), "Arena", "POA", NOW.minusSeconds(60));
  }

  private Evento stored(EstadoEvento estado, String imagem) {
    Evento e = new Evento(UUID.randomUUID(), OWNER, dados(), imagem, estado, NOW);
    when(eventos.buscar(e.id())).thenReturn(Optional.of(e));
    when(eventos.mudarEstado(eq(e.id()), any(), any())).thenReturn(true);
    return e;
  }

  @Test
  void createStoresDraftOwnedByTheCaller() {
    Evento e = service.criar(OWNER, dados());

    assertThat(e.estado()).isEqualTo(EstadoEvento.RASCUNHO);
    assertThat(e.organizadorUsuarioId()).isEqualTo(OWNER);
    assertThat(e.criadoEm()).isEqualTo(NOW);
    verify(eventos).inserir(e);
  }

  @Test
  void otherOrganizersEventLooksMissing() {
    Evento e = stored(EstadoEvento.RASCUNHO, null);

    assertThatThrownBy(() -> service.consultar(OTHER, e.id()))
        .isInstanceOf(EventoNaoEncontradoException.class);
    assertThatThrownBy(() -> service.alterar(OTHER, e.id(), dados()))
        .isInstanceOf(EventoNaoEncontradoException.class);
    assertThatThrownBy(() -> service.cancelar(OTHER, e.id()))
        .isInstanceOf(EventoNaoEncontradoException.class);
    assertThatThrownBy(() -> service.consultar(OWNER, UUID.randomUUID()))
        .isInstanceOf(EventoNaoEncontradoException.class);
    verify(eventos, never()).atualizar(any());
    verify(eventos, never()).mudarEstado(any(), any(), any());
  }

  @Test
  void updateWritesTheNewFields() {
    Evento e = stored(EstadoEvento.RASCUNHO, null);

    Evento novo = service.alterar(OWNER, e.id(), dados());

    verify(eventos).atualizar(novo);
  }

  @Test
  void publishWritesTheStateAndTheOutboxMessageWithTheSectors() {
    Evento e = stored(EstadoEvento.RASCUNHO, "/api/inventario/imagens/a.png");
    UUID setor = UUID.randomUUID();
    when(composicao.de(e.id()))
        .thenReturn(new Composicao(List.of(new SetorResumo(setor, "Pista", "PISTA", 500)), true));

    Evento publicado = service.publicar(OWNER, e.id());

    assertThat(publicado.estado()).isEqualTo(EstadoEvento.PUBLICADO);
    verify(eventos).mudarEstado(e.id(), EstadoEvento.RASCUNHO, EstadoEvento.PUBLICADO);
    ArgumentCaptor<NovaMensagem> captor = ArgumentCaptor.forClass(NovaMensagem.class);
    verify(outbox).registrar(captor.capture(), eq(NOW));
    NovaMensagem m = captor.getValue();
    assertThat(m.tipoEvento()).isEqualTo("event.published");
    assertThat(m.agregadoTipo()).isEqualTo("EVENTO");
    assertThat(m.agregadoId()).isEqualTo(e.id());
    assertThat(m.payload())
        .containsEntry("eventoId", e.id().toString())
        .containsEntry("organizadorUsuarioId", OWNER.toString())
        .containsEntry("nome", "Show")
        .containsEntry("local", "Arena");
    assertThat(m.payload().get("setores"))
        .isEqualTo(
            List.of(
                Map.of(
                    "setorId",
                    setor.toString(),
                    "nome",
                    "Pista",
                    "tipo",
                    "PISTA",
                    "capacidade",
                    500)));
  }

  @Test
  void refusedPublicationWritesNothing() {
    Evento e = stored(EstadoEvento.RASCUNHO, null);
    when(composicao.de(e.id())).thenReturn(new Composicao(List.of(), false));

    assertThatThrownBy(() -> service.publicar(OWNER, e.id()))
        .isInstanceOf(PublicacaoNegadaException.class);

    verify(eventos, never()).mudarEstado(any(), any(), any());
    verify(outbox, never()).registrar(any(), any());
  }

  @Test
  void losingTheRaceForTheStateWritesNoMessage() {
    Evento e = stored(EstadoEvento.RASCUNHO, "/api/inventario/imagens/a.png");
    when(composicao.de(e.id()))
        .thenReturn(
            new Composicao(List.of(new SetorResumo(UUID.randomUUID(), "P", "PISTA", 1)), true));
    when(eventos.mudarEstado(e.id(), EstadoEvento.RASCUNHO, EstadoEvento.PUBLICADO))
        .thenReturn(false);

    assertThatThrownBy(() -> service.publicar(OWNER, e.id()))
        .isInstanceOf(TransicaoInvalidaException.class);

    verify(outbox, never()).registrar(any(), any());
  }

  @Test
  void closeAndCancelChangeTheStateWithoutMessages() {
    Evento publicado = stored(EstadoEvento.PUBLICADO, "/x");
    Evento rascunho = stored(EstadoEvento.RASCUNHO, "/x");

    assertThat(service.encerrar(OWNER, publicado.id()).estado()).isEqualTo(EstadoEvento.ENCERRADO);
    assertThat(service.cancelar(OWNER, rascunho.id()).estado()).isEqualTo(EstadoEvento.CANCELADO);

    verify(outbox, never()).registrar(any(), any());
  }

  @Test
  void closeLosingTheRaceIsConflict() {
    Evento e = stored(EstadoEvento.PUBLICADO, "/x");
    when(eventos.mudarEstado(e.id(), EstadoEvento.PUBLICADO, EstadoEvento.ENCERRADO))
        .thenReturn(false);

    assertThatThrownBy(() -> service.encerrar(OWNER, e.id()))
        .isInstanceOf(TransicaoInvalidaException.class);
  }

  @Test
  void imageIsStoredAndTheOldOneRemoved() {
    Evento e = stored(EstadoEvento.RASCUNHO, "/api/inventario/imagens/velha.png");
    when(imagens.salvar(any(), eq(TipoImagem.PNG))).thenReturn("nova.png");

    Evento novo = service.enviarImagem(OWNER, e.id(), pngBytes());

    assertThat(novo.imagemUrl()).isEqualTo("/api/inventario/imagens/nova.png");
    verify(eventos).atualizar(novo);
    verify(imagens).remover("velha.png");
  }

  @Test
  void newImageIsRemovedWhenTheDatabaseUpdateFails() {
    Evento e = stored(EstadoEvento.RASCUNHO, "/api/inventario/imagens/velha.png");
    when(imagens.salvar(any(), any())).thenReturn("nova.png");
    org.mockito.Mockito.doThrow(new IllegalStateException("db down"))
        .when(eventos)
        .atualizar(any());

    assertThatThrownBy(() -> service.enviarImagem(OWNER, e.id(), pngBytes()))
        .isInstanceOf(IllegalStateException.class);

    verify(imagens).remover("nova.png");
    verify(imagens, never()).remover("velha.png");
  }

  @Test
  void invalidOrOversizedImagesAreRefusedBeforeTouchingTheDisk() {
    Evento e = stored(EstadoEvento.RASCUNHO, null);

    assertThatThrownBy(() -> service.enviarImagem(OWNER, e.id(), "texto".getBytes()))
        .isInstanceOfSatisfying(
            ImagemRejeitadaException.class,
            ex ->
                assertThat(ex.motivo())
                    .isEqualTo(ImagemRejeitadaException.Motivo.TIPO_NAO_SUPORTADO));
    byte[] grande = new byte[EventoService.MAX_IMAGEM_BYTES + 1];
    System.arraycopy(pngBytes(), 0, grande, 0, 8);
    assertThatThrownBy(() -> service.enviarImagem(OWNER, e.id(), grande))
        .isInstanceOfSatisfying(
            ImagemRejeitadaException.class,
            ex ->
                assertThat(ex.motivo())
                    .isEqualTo(ImagemRejeitadaException.Motivo.TAMANHO_EXCEDIDO));
    verify(imagens, never()).salvar(any(), any());
  }

  @Test
  void imageOfPublishedEventIsRefused() {
    Evento e = stored(EstadoEvento.PUBLICADO, "/x");

    assertThatThrownBy(() -> service.enviarImagem(OWNER, e.id(), pngBytes()))
        .isInstanceOf(TransicaoInvalidaException.class);
    verify(imagens, never()).salvar(any(), any());
  }

  @Test
  void imagesAreReadWithTheTypeOfTheirExtension() {
    when(imagens.ler("a.png")).thenReturn(Optional.of(new byte[] {1}));

    assertThat(service.lerImagem("a.png"))
        .hasValueSatisfying(i -> assertThat(i.tipo()).isEqualTo(TipoImagem.PNG));
    assertThat(service.lerImagem("a")).isEmpty();
    assertThat(service.lerImagem("a.exe")).isEmpty();
    assertThat(service.lerImagem("b.png")).isEmpty();
    verify(imagens, never()).ler(eq("a.exe"));
  }

  private static byte[] pngBytes() {
    return new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
  }
}
