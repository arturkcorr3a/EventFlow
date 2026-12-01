# Proposal

## Why

A US-35 ([cartão no Trello](https://trello.com/c/WLmbt4vg)), do épico E6 (Emissão de ingressos e notificações), pede que o Cliente receba um ingresso em PDF com QR Code para apresentar na entrada do evento. Hoje o serviço de Emissão é só o esqueleto da US-11: não gera documento, não assina nada e não lê a variável `PDF_STORAGE_DIR`, que o Compose já reserva para esta história.

Critérios de aceitação da história:

1. O PDF tem evento, data, local, setor, assento, nome do titular, código do ingresso e carimbo de tempo da emissão.
2. O QR Code contém um token assinado (ex.: JWS ou HMAC) que não pode ser forjado nem alterado.
3. O PDF é armazenado para ser anexado ao comprovante sem ser regerado.

Checklist do cartão: US-35.1 gerar o token assinado do ingresso e o QR Code; US-35.2 modelo do PDF e geração (biblioteca a escolher); US-35.3 carimbo de tempo da emissão no documento; US-35.4 armazenamento do PDF (volume local ou MinIO).

A US-34 (consumir `order.paid` e criar o `INGRESSO`) ainda não existe. Por isso esta mudança entrega a geração do documento como um caso de uso da Emissão, com entrada e saída bem definidas, que a US-34 vai chamar para cada ingresso emitido e cujo resultado (`qr_token` e `pdf_ref`) ela vai gravar no `INGRESSO`.

## What Changes

- **Código do ingresso.** Regra de domínio que gera o código impresso no ingresso (`INGRESSO.codigo`): 12 caracteres do alfabeto Base32 de Crockford (sem letras ambíguas), agrupados como `XXXX-XXXX-XXXX`, a partir de um gerador aleatório seguro. A US-34 usa a mesma regra ao criar o ingresso.
- **Token assinado.** O `qr_token` é um JWS compacto com HMAC-SHA256 (`HS256`), com o id do ingresso, o código, o evento e o instante da emissão. A chave vem da variável nova e obrigatória `INGRESSO_TOKEN_SECRET` (no mínimo 32 bytes); sem ela, ou com menos bytes, o serviço não sobe. Um verificador recusa token alterado, assinado com outra chave, com outro algoritmo ou malformado.
- **QR Code.** O QR Code impresso no PDF codifica exatamente o `qr_token`.
- **PDF.** Uma página A4 com evento, data e hora do evento, local, setor, assento (ou "Pista — sem assento marcado"), nome do titular, código do ingresso, o QR Code e o carimbo de tempo da emissão, no horário de Brasília e em UTC. O instante da emissão também vai para a data de criação nos metadados do PDF.
- **Armazenamento.** O PDF é gravado em `PDF_STORAGE_DIR` (volume `ingressos-pdf` no Compose) como `<ingressoId>.pdf`, com escrita atômica. O caso de uso devolve o `pdf_ref`. Uma nova chamada para um ingresso que já tem PDF devolve o mesmo `pdf_ref` sem regerar o arquivo, e a leitura pelo `pdf_ref` (que a US-36 usará para o anexo) devolve os bytes gravados.

Fora do escopo: consumir `order.paid`, criar a tabela `INGRESSO` e publicar `ticket.issued` (US-34); rota de download do PDF pela SPA (carteira de ingressos); validação do QR Code na portaria (modelo de dados, seção 12, ponto 3); MinIO; carimbo de tempo de uma autoridade externa (RFC 3161); rotação da chave de assinatura além do `kid` no cabeçalho.

## Capabilities

### New Capabilities

- `ingresso-pdf`: código do ingresso, token assinado do QR Code e sua verificação, documento PDF com os dados do ingresso, QR Code e carimbo de tempo, e o armazenamento imutável do PDF referenciado por `pdf_ref`.

### Modified Capabilities

Nenhuma.

## Impact

- **Emissão (`services/emissao`):** código novo em `domain` (`CodigoIngresso`, `DadosIngresso`, `DocumentoIngresso`, `ClaimsIngresso`), `application` (`DocumentoIngressoService` e as portas `TicketTokenSigner`, `TicketPdfRenderer` e `PdfStorage`) e em adaptadores novos para assinatura (Nimbus JOSE, já presente pelo resource server), QR Code (ZXing), PDF (Apache PDFBox) e arquivos locais. Dependências novas no `pom.xml`: `org.apache.pdfbox:pdfbox` e `com.google.zxing:core`. Sem migração e sem rota HTTP.
- **Configuração:** `INGRESSO_TOKEN_SECRET` passa a ser obrigatória e `PDF_STORAGE_DIR` deixa de ser reservada. Entram no `RequiredEnvironmentVariables`, no `docker-compose.yml` (o segredo pelo `.env` da raiz, como o do IAM), no `.env.example` da raiz e no do serviço. Quem já tem um `.env` precisa acrescentar a variável; o CI copia o `.env.example`.
- **Documentos:** `services/emissao/README.md` (configuração e geração do ingresso), `docs/modelo-dados-conceitual.md` (seção 12, ponto 5, e as restrições do `INGRESSO` da US-35) e `docs/arquitetura-c4.md` (situação da Emissão), só nas linhas da US-35.
