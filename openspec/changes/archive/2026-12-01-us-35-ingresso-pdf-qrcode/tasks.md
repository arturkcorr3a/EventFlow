# Tasks

Os grupos correspondem aos itens do checklist do cartão da US-35 no Trello: grupo 2 ao US-35.1 (token e QR Code), grupo 3 ao US-35.2 e ao US-35.3 (PDF e carimbo de tempo) e grupo 4 ao US-35.4 (armazenamento). As decisões citadas (D1 a D7) estão em `design.md`. Comandos Maven rodam em `services/emissao`.

## 1. Domínio e configuração

- [x] 1.1 Implementar no `domain` `CodigoIngresso` (alfabeto de Crockford, `XXXX-XXXX-XXXX`, gerador por parâmetro), `DadosIngresso` (campos obrigatórios, assento opcional), `DocumentoIngresso` e `ClaimsIngresso` (D1, D7). Verificar com `CodigoIngressoTest` (formato, 10.000 códigos sem repetição, sequência fixa com gerador controlado) e `DadosIngressoTest` (campos obrigatórios ausentes ou em branco recusados)
- [x] 1.2 Acrescentar `INGRESSO_TOKEN_SECRET` e `PDF_STORAGE_DIR` ao `RequiredEnvironmentVariables` e as propriedades `emissao.ingresso.token-secret` e `emissao.ingresso.pdf-dir` ao `application.yaml` (D6). Verificar com `RequiredEnvironmentVariablesTest` (cada variável ausente é citada na mensagem)
- [x] 1.3 Criar o pacote de adaptadores `document` e a regra no `ArchitectureTest` (D7). Verificar com `./mvnw test -Dtest=ArchitectureTest`

## 2. Token assinado (US-35.1)

- [x] 2.1 Criar a porta `TicketTokenSigner` e o `JwsTicketTokenSigner` com HS256 e `kid` `ingresso-v1` pelo Nimbus, recusando chave com menos de 32 bytes (D2, D6). Verificar com `JwsTicketTokenSignerTest`: dados devolvidos pela verificação; mesmo token para os mesmos dados; recusa de conteúdo alterado, outra chave, `alg` `none`, outro `kid` e texto malformado; chave de 31 bytes recusada com mensagem que cita a variável e não mostra o valor

## 3. PDF, QR Code e carimbo de tempo (US-35.2 e US-35.3)

- [x] 3.1 Acrescentar `org.apache.pdfbox:pdfbox` (3.0.x) e `com.google.zxing:core` (3.5.x) ao `pom.xml`, com as versões em propriedades como as demais
- [x] 3.2 Criar a porta `TicketPdfRenderer` e o `PdfBoxTicketRenderer`: página A4, dados do ingresso, assento ou "Pista — sem assento marcado", QR Code do token, rodapé com o carimbo em Brasília e em UTC, `CreationDate` igual a `emitidoEm`, troca de caracteres fora da WinAnsi por `?` (D3, D4). Verificar com `PdfBoxTicketRendererTest`: texto extraído com o `PDFTextStripper` contém os campos e as datas do cenário da spec; uma página; ingresso de pista; carimbo e metadados; QR Code lido com o ZXing da página renderizada a 200 dpi é igual ao token; nome com emoji não falha

## 4. Armazenamento e caso de uso (US-35.4)

- [x] 4.1 Criar a porta `PdfStorage` e o `LocalPdfStorage` (D5): `exists`, gravação atômica com temporário e link para o nome final (`createLink`), sem sobrescrever, `read` só de nome simples `.pdf` dentro do diretório, criação do diretório na subida. Verificar com `LocalPdfStorageTest` (com `@TempDir`): arquivo gravado começa com `%PDF-`; segunda gravação não altera conteúdo nem data de modificação; leitura devolve os bytes; `../segredo.pdf`, nome com barra e nome sem `.pdf` recusados; falha no meio da escrita não deixa arquivo final nem temporário
- [x] 4.2 Implementar o `DocumentoIngressoService.gerar(DadosIngresso)` (D1): assina, devolve o `pdf_ref` existente sem renderizar quando já há PDF, senão renderiza e grava. Verificar com `DocumentoIngressoServiceTest` (Mockito): primeira chamada assina, renderiza e grava; com PDF existente, não renderiza nem grava e devolve o mesmo `pdf_ref` e token; falha da gravação é propagada
- [x] 4.3 Criar o `DocumentoIngressoIT` com o contexto do serviço (PostgreSQL pelo Testcontainers, como o `BaseServiceIT`), `INGRESSO_TOKEN_SECRET` de teste e `PDF_STORAGE_DIR` temporário: gera o documento de ponta a ponta, confere o arquivo, o QR Code lido do PDF e a verificação do token, e confere que a segunda chamada não regrava. Verificar com `./mvnw verify -Dit.test=DocumentoIngressoIT`
- [x] 4.4 Confirmar com o `RequiredEnvironmentVariablesTest` ou um teste de subida que a Emissão não sobe com `INGRESSO_TOKEN_SECRET` de 31 bytes, com a mensagem da spec

## 5. Ambiente e documentação

- [x] 5.1 Passar `INGRESSO_TOKEN_SECRET` à Emissão no `docker-compose.yml` com `${INGRESSO_TOKEN_SECRET:?...}`, acrescentar um valor fictício de 32 bytes ou mais ao `.env.example` da raiz e ao `services/emissao/.env.example`, e tirar o PDF do comentário de variáveis reservadas (D6). Verificar com `docker compose config` e com o smoke test do CI
- [x] 5.2 Documentar em `services/emissao/README.md` as variáveis (`INGRESSO_TOKEN_SECRET` obrigatória, `PDF_STORAGE_DIR` em uso), o formato do código e do token, o leiaute do PDF e o armazenamento. Verificar relendo a seção
- [x] 5.3 Atualizar só as linhas da US-35 em `docs/modelo-dados-conceitual.md` (seção 12, ponto 5, resolvido com o volume; restrições do `qr_token` e do `pdf_ref`) e em `docs/arquitetura-c4.md` (situação da Emissão), apontando a interpretação do carimbo de tempo (D4). Verificar relendo as seções
- [x] 5.4 Rodar `./mvnw -B spotless:check checkstyle:check verify` completo (cobertura do `domain` ≥ 70%) e `openspec validate us-35-ingresso-pdf-qrcode --strict` (o `verify` completo passou no CI do PR #36; o `openspec validate --strict` não foi executado porque o CLI não estava instalado, e o formato foi conferido à mão contra as specs já arquivadas)

## Workflow follow-up

- Arquivar a mudança (`/opsx:archive`) na própria branch, antes do PR, num commit próprio.
- Abrir o PR para `develop` com o título `feat: US-35 ingresso em PDF com QR Code e carimbo de tempo` e acompanhar o `ci-ok`.
- Marcar os itens US-35.1 a US-35.4 no cartão do Trello, aplicar a etiqueta "Em revisão" e registrar o link do PR (feito por uma pessoa).
