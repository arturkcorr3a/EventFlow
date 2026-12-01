# imagem-evento Specification

## Purpose

Define o envio, a validação, o armazenamento e a entrega pública da imagem de um evento.

## Requirements

### Requirement: Envio da imagem do evento
O Inventário DEVE (MUST) aceitar `PUT /api/inventario/organizador/eventos/{id}/imagem` com o arquivo em `multipart/form-data` (parte `arquivo`), somente do dono do evento e somente com o evento em `RASCUNHO`, e responder `200` com o `imagemUrl` do evento. Um novo envio DEVE (MUST) substituir a imagem anterior. O Inventário DEVE (MUST) aceitar só PNG, JPEG e WebP, reconhecidos pelos primeiros bytes do arquivo e não pelo nome ou pelo `Content-Type` informado, com no máximo 2 MiB, e recusar com `415` um tipo diferente e com `413` um arquivo maior, sem alterar a imagem atual.

#### Scenario: Imagem válida
- **QUANDO** o dono envia um PNG de 100 KiB para um evento `RASCUNHO`
- **ENTÃO** o Inventário responde `200` com um `imagemUrl` e o evento passa a tê-lo

#### Scenario: Arquivo que não é imagem
- **QUANDO** o dono envia um arquivo de texto chamado `foto.png`
- **ENTÃO** o Inventário responde `415` e o evento continua sem imagem

#### Scenario: Arquivo grande demais
- **QUANDO** o dono envia uma imagem de 3 MiB
- **ENTÃO** o Inventário responde `413` e a imagem atual não muda

#### Scenario: Substituição
- **QUANDO** o dono envia uma segunda imagem válida
- **ENTÃO** o `imagemUrl` passa a apontar para a nova imagem e a anterior deixa de ser servida

#### Scenario: Evento publicado
- **QUANDO** o dono envia uma imagem para um evento `PUBLICADO`
- **ENTÃO** o Inventário responde `409` e a imagem não muda

### Requirement: Nome e armazenamento seguros
O Inventário DEVE (MUST) gravar a imagem em `IMAGENS_DIR` com um nome gerado pelo serviço (UUID mais a extensão do tipo detectado), ignorando por completo o nome enviado pelo cliente, e DEVE (MUST) guardar no evento só o `imagemUrl` relativo ao serviço (`/api/inventario/imagens/<nome>`).

#### Scenario: Nome do cliente ignorado
- **QUANDO** o dono envia um arquivo chamado `../../etc/passwd.png` com conteúdo PNG válido
- **ENTÃO** o arquivo é gravado em `IMAGENS_DIR` com nome gerado e nada é gravado fora desse diretório

### Requirement: Entrega pública da imagem
O Inventário DEVE (MUST) servir a imagem em `GET /api/inventario/imagens/{nome}` sem exigir token, com o `Content-Type` do tipo detectado e `Cache-Control` de longa duração (o nome muda a cada envio). Um nome que não corresponde a um arquivo gravado DEVE (MUST) responder `404`, e um nome que contém separador de diretório, mesmo codificado, nunca DEVE (MUST) ser servido (a proteção da borda HTTP pode recusá-lo com `400` antes de chegar ao serviço).

#### Scenario: Imagem servida sem token
- **QUANDO** alguém sem token pede o `imagemUrl` de um evento
- **ENTÃO** o Inventário responde `200` com os bytes enviados e o `Content-Type` `image/png`

#### Scenario: Tentativa de sair do diretório
- **QUANDO** o pedido é `GET /api/inventario/imagens/..%2F..%2Fetc%2Fpasswd`
- **ENTÃO** a imagem não é servida (resposta `400` ou `404`, nunca `200`)

### Requirement: Imagens persistem entre subidas
O ambiente local DEVE (MUST) guardar `IMAGENS_DIR` em um volume nomeado do Docker Compose, de modo que as imagens sobrevivam a `docker compose down` e só sejam apagadas por `docker compose down -v`.

#### Scenario: Imagem após reiniciar o ambiente
- **QUANDO** o ambiente é derrubado com `docker compose down` e subido de novo
- **ENTÃO** o `imagemUrl` de um evento já cadastrado continua respondendo `200`
