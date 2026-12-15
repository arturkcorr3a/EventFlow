package br.pucrs.eventflow.inventario.api;

import br.pucrs.eventflow.inventario.application.EventoService;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public delivery of event images. */
@RestController
@RequestMapping("/api/inventario/imagens")
class ImagemController {

  private final EventoService service;

  ImagemController(EventoService service) {
    this.service = service;
  }

  @GetMapping("/{nome:.+}")
  ResponseEntity<byte[]> ler(@PathVariable String nome) {
    return service
        .lerImagem(nome)
        .map(
            imagem ->
                ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(imagem.tipo().contentType()))
                    // The name changes with every upload, so the image never changes under it.
                    .cacheControl(
                        CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                    .header("X-Content-Type-Options", "nosniff")
                    .body(imagem.conteudo()))
        .orElseGet(() -> ResponseEntity.notFound().build());
  }
}
