package br.pucrs.eventflow.emissao.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.emissao.domain.DadosIngresso;
import br.pucrs.eventflow.emissao.domain.DocumentoIngresso;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Use case of the ticket document (US-35, design D1). */
class DocumentoIngressoServiceTest {

  static final UUID INGRESSO = UUID.fromString("3f2b8c1e-5a6d-4e7f-9b0a-1c2d3e4f5a6b");
  static final String REF = "3f2b8c1e-5a6d-4e7f-9b0a-1c2d3e4f5a6b.pdf";
  static final byte[] PDF = {'%', 'P', 'D', 'F', '-'};

  private final TicketTokenSigner signer = mock(TicketTokenSigner.class);
  private final TicketPdfRenderer renderer = mock(TicketPdfRenderer.class);
  private final PdfStorage storage = mock(PdfStorage.class);
  private final DocumentoIngressoService service =
      new DocumentoIngressoService(signer, renderer, storage);

  private final DadosIngresso dados =
      new DadosIngresso(
          INGRESSO,
          "7K3M-Q9TB-2XHR",
          UUID.randomUUID(),
          "Festival de Verão",
          Instant.parse("2027-01-15T22:00:00Z"),
          "Arena Porto Alegre",
          "Cadeira Inferior",
          "Fila C, assento 12",
          "Maria Silva",
          Instant.parse("2026-12-01T15:30:05Z"));

  @Test
  void firstCallSignsRendersAndStores() {
    when(signer.sign(dados.claims())).thenReturn("token");
    when(storage.exists(REF)).thenReturn(false);
    when(renderer.render(dados, "token")).thenReturn(PDF);
    when(storage.storeIfAbsent(REF, PDF)).thenReturn(true);

    DocumentoIngresso documento = service.gerar(dados);

    assertThat(documento).isEqualTo(new DocumentoIngresso("token", REF));
    verify(storage).storeIfAbsent(REF, PDF);
  }

  @Test
  void storedPdfIsNotRenderedNorStoredAgain() {
    when(signer.sign(dados.claims())).thenReturn("token");
    when(storage.exists(REF)).thenReturn(true);

    DocumentoIngresso documento = service.gerar(dados);

    assertThat(documento).isEqualTo(new DocumentoIngresso("token", REF));
    verify(renderer, never()).render(any(), any());
    verify(storage, never()).storeIfAbsent(any(), any());
  }

  @Test
  void concurrentlyStoredPdfStillGivesTheReference() {
    when(signer.sign(dados.claims())).thenReturn("token");
    when(renderer.render(dados, "token")).thenReturn(PDF);
    when(storage.storeIfAbsent(REF, PDF)).thenReturn(false);

    assertThat(service.gerar(dados)).isEqualTo(new DocumentoIngresso("token", REF));
  }

  @Test
  void failedStorageIsPropagated() {
    when(signer.sign(dados.claims())).thenReturn("token");
    when(renderer.render(dados, "token")).thenReturn(PDF);
    when(storage.storeIfAbsent(REF, PDF))
        .thenThrow(new UncheckedIOException(new java.io.IOException("disk full")));

    assertThatThrownBy(() -> service.gerar(dados)).isInstanceOf(UncheckedIOException.class);
  }
}
