# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/ingresso-pdf/spec.md`.

Estado atual que molda a abordagem (`develop` em ab89522, depois da US-16):

- **Emissão (`services/emissao`):** só o esqueleto da US-11, com os pacotes vazios, o `SecurityConfig` da US-14, o `RequiredEnvironmentVariables` (exige `DB_URL`, `DB_USER`, `DB_PASSWORD`, `KEYCLOAK_ISSUER_URI` e `KEYCLOAK_JWK_SET_URI`) e a `V1__base.sql` sem tabelas. O `ArchitectureTest` impede o `domain` de depender do Spring e o `application` de depender dos adaptadores.
- **Compose:** a Emissão já recebe `PDF_STORAGE_DIR=/data/ingressos`, montado no volume nomeado `ingressos-pdf`, marcada como reservada para a US-35. Segredos vêm do `.env` da raiz com `${VAR:?...}` (como `KEYCLOAK_IAM_CLIENT_SECRET`), e o CI faz `cp .env.example .env` antes do smoke test.
- **Contrato:** o `order.paid` (mensageria, seção 5.4) traz por valor `eventoNome`, `eventoDataHora`, `eventoLocal`, `clienteNome` e, por item, `setorNome` e `assentoRotulo` (nulo em pista). O `INGRESSO` (modelo de dados, seção 7) guarda essas cópias, mais `codigo` (único), `qr_token`, `pdf_ref` e `emitido_em` ("carimbo de tempo"). As restrições do modelo pedem que o `qr_token` seja assinado com a chave na configuração, nunca no banco, e que o PDF não seja regerado.
- **Arquitetura C4:** o armazenamento dos PDFs é o volume Docker `ingressos-pdf`, e o PDF é referenciado por `INGRESSO.pdf_ref`.
- **Dependências já presentes:** o starter do resource server traz o `nimbus-jose-jwt`, que assina e verifica JWS.

## Goals / Non-Goals

**Goals:**

- Entregar à US-34 um caso de uso pronto, `DocumentoIngressoService.gerar(DadosIngresso)`, que devolve `qr_token` e `pdf_ref` e pode ser chamado de novo sem efeito colateral (o consumidor de `order.paid` é idempotente e pode reprocessar).
- Cada cenário da spec coberto por teste automatizado, inclusive a leitura do QR Code a partir do PDF renderizado.
- Manter o `domain` em Java puro, com a cobertura de 70%.

**Non-Goals:**

- Criar o `INGRESSO`, consumir `order.paid` e publicar `ticket.issued` (US-34).
- Rota HTTP de download do PDF e validação do QR Code na portaria.
- Carimbo de tempo de uma autoridade externa (RFC 3161) e assinatura digital do PDF.
- MinIO ou outro armazenamento de objetos.

## Decisions

### D1. Fronteira com a US-34: um caso de uso sem banco

A US-35 não cria tabela. O caso de uso recebe um `DadosIngresso` (id do ingresso, código, id e nome do evento, data e hora do evento, local, setor, assento ou nulo, titular e `emitidoEm`) e devolve um `DocumentoIngresso(qrToken, pdfRef)`. A US-34, ao consumir `order.paid`, gera o código, fixa `emitidoEm`, chama o caso de uso e grava o resultado no `INGRESSO` na mesma transação da sua deduplicação.

Como o arquivo é a única coisa gravada aqui, a idempotência é pelo arquivo: se `<ingressoId>.pdf` já existe, o caso de uso não gera nada e devolve o mesmo `pdf_ref`. O token é determinístico (D2), então sai igual nas duas chamadas sem ser guardado.

*Alternativa descartada:* criar já o `INGRESSO` só com `qr_token` e `pdf_ref`. Anteciparia o esquema da US-34 sem o consumidor que o preenche, e as duas histórias disputariam a mesma migração.

### D2. Token: JWS compacto com HS256 pelo Nimbus

- **Formato:** JWS compacto, cabeçalho `{"alg":"HS256","kid":"ingresso-v1"}` e conteúdo `{"sub": ingressoId, "cod": codigo, "evt": eventoId, "iat": segundos}`. Cabe com folga num QR Code legível no papel e no celular (cerca de 200 caracteres).
- **Por que HMAC:** quem assina e quem vai validar na portaria é a própria Emissão (C4, Operador), então não há terceiro que precise da chave pública. HMAC é simples, rápido e já suportado pelo `nimbus-jose-jwt` que o projeto carrega, sem dependência nova.
- **Determinismo:** HMAC não tem aleatoriedade e o `iat` vem de `emitidoEm`, então os mesmos dados geram o mesmo token (cenário "Mesmo ingresso, mesmo token").
- **Sem `exp`:** o ingresso vale até ser usado; a regra de uso único é da validação de entrada, fora do escopo.
- **Verificação:** aceita só `HS256` com o `kid` conhecido e assinatura válida; qualquer outra coisa (incluindo `none` e JSON alterado) resulta em vazio. O `kid` deixa espaço para rotação da chave no futuro, sem implementá-la agora.
- **Chave:** `INGRESSO_TOKEN_SECRET`, no mínimo 32 bytes em UTF-8 (o tamanho mínimo de chave do HS256, que o Nimbus também exige). Validada na subida (D6).

*Alternativas descartadas:* (a) assinatura assimétrica (ES256), útil só se outro sistema validasse sem a chave privada, o que o projeto não prevê; (b) HMAC "cru" num formato próprio, que repetiria o que o JWS já padroniza.

### D3. PDF com Apache PDFBox e QR Code com ZXing

- **PDFBox 3.0.x** (Apache 2.0): desenha texto e imagem numa página A4, define os metadados e, nos testes, extrai o texto (`PDFTextStripper`) e renderiza a página (`PDFRenderer`), sem outra biblioteca. Fonte padrão Helvetica (as 14 fontes base do PDF), cuja codificação WinAnsi cobre os acentos do português e o travessão de "Pista — sem assento marcado".
- **ZXing `core` 3.5.x** (Apache 2.0): gera a matriz do QR Code com correção de erro `M` e margem de 4 módulos; o adaptador a converte em imagem sem perdas e o PDFBox a insere. Nos testes, o próprio ZXing lê o QR Code da página renderizada.
- **Leiaute:** título "Ingresso", nome do evento em destaque, bloco de dados (data e hora, local, setor, assento, titular, código), QR Code à direita e, no rodapé, o carimbo de tempo (D4). O leiaute fica num único adaptador, `PdfBoxTicketRenderer`, atrás da porta `TicketPdfRenderer`.

*Alternativas descartadas:* (a) OpenPDF, com licença LGPL/MPL e uso parecido, sem vantagem; (b) gerar HTML e converter (Flying Saucer), uma camada a mais só para o leiaute.

### D4. Carimbo de tempo

O "carimbo de tempo da emissão" é o instante `emitidoEm` que a US-34 fixa e grava em `INGRESSO.emitido_em`. Ele aparece no rodapé do PDF como "Emitido em dd/MM/yyyy HH:mm:ss (horário de Brasília)" seguido do ISO 8601 em UTC, vai para `CreationDate` nos metadados do PDF e é o `iat` do token. Assim, o papel, os metadados e o QR Code dizem o mesmo instante, e o token impede alterar a data impressa sem ser percebido na validação.

As datas aparecem em `America/Sao_Paulo`, porque a plataforma é de eventos no Brasil e o cadastro do evento (US-18) não guarda fuso. Se um dia houver evento em outro fuso, o fuso passa a fazer parte do `DadosIngresso`.

*Ponto apontado:* o cartão não diz se "carimbo de tempo" é só o instante impresso ou um carimbo de uma autoridade de tempo (RFC 3161). Este design adota o primeiro, coerente com o modelo de dados ("`emitido_em` carimbo de tempo"); o segundo exigiria um serviço externo que o ambiente não tem.

### D5. Armazenamento no volume, com escrita atômica

- **Onde:** `PDF_STORAGE_DIR`, o volume `ingressos-pdf` já previsto no Compose e na C4. Isso fecha a decisão pendente do modelo de dados (seção 12, ponto 5) sem MinIO, que acrescentaria um contêiner e credenciais sem ganho para uma única instância.
- **Nome:** `<ingressoId>.pdf`, e o `pdf_ref` é esse nome relativo, para que o diretório possa mudar sem migrar dados.
- **Escrita:** grava num arquivo temporário oculto no mesmo diretório e cria um link para o nome final (`Files.createLink`), um passo atômico que falha se o nome já existe; depois o temporário é apagado, com sucesso ou falha. Se o destino já existe, a gravação não acontece (D1). Um `ATOMIC_MOVE` não serviria: no Linux, ele substitui o destino existente em vez de falhar.
- **Corrida:** duas chamadas simultâneas para o mesmo ingresso podem gerar o PDF duas vezes, mas só o primeiro link vence e a outra descarta o seu temporário, então o arquivo final é um só e nunca é regravado. Na prática a US-34 serializa pelo `EVENTO_PROCESSADO`.
- **Leitura:** `read(pdfRef)` aceita só um nome simples terminado em `.pdf`, resolvido dentro do diretório e conferido depois de normalizado, para não servir de leitura arbitrária quando a US-36 anexar o arquivo.

### D6. Configuração e falha na subida

`INGRESSO_TOKEN_SECRET` e `PDF_STORAGE_DIR` entram na lista do `RequiredEnvironmentVariables`, que já falha a subida nomeando as variáveis ausentes. O tamanho mínimo da chave é conferido na criação do adaptador de assinatura, com uma mensagem que cita a variável e os 32 bytes, sem mostrar o valor. O diretório é criado na subida se não existir.

No Compose, `INGRESSO_TOKEN_SECRET: ${INGRESSO_TOKEN_SECRET:?set it in .env (cp .env.example .env)}`, com um valor fictício de desenvolvimento no `.env.example` da raiz, como já é feito com o segredo do IAM. O comentário "Reserved" deixa de citar o PDF.

### D7. Camadas e nomes

| Camada | Classes |
|---|---|
| `domain` | `CodigoIngresso` (geração e formato), `DadosIngresso` (validação dos campos obrigatórios), `DocumentoIngresso`, `ClaimsIngresso` |
| `application` | `DocumentoIngressoService`; portas `TicketTokenSigner` (assinar e verificar), `TicketPdfRenderer`, `PdfStorage` |
| `document` (novo) | `JwsTicketTokenSigner` (Nimbus), `PdfBoxTicketRenderer` (PDFBox e ZXing), `LocalPdfStorage` |

Um pacote novo de adaptadores, `document`, mantém o PDFBox, o ZXing e o Nimbus fora do `application`. O `ArchitectureTest` ganha a regra de que `document` não depende de `api`, `persistence`, `messaging` nem `workers`, e o `application` passa a não depender dele, como dos demais adaptadores.

`CodigoIngresso` recebe o gerador aleatório (`RandomGenerator`) por parâmetro, para os testes fixarem a sequência; em produção, `SecureRandom`.

## Risks / Trade-offs

- **Vazamento da chave permite forjar ingressos.** → A chave só existe em variável de ambiente, não é registrada em log e tem tamanho mínimo; a rotação usa o `kid` quando for necessária.
- **PDF de uma instância não é visto por outra.** → O Compose tem uma instância da Emissão; com várias, o volume precisa ser compartilhado ou trocado por armazenamento de objetos, o que fica registrado no README.
- **Tamanho da imagem do serviço.** → PDFBox e ZXing somam poucos megabytes; aceitável.
- **Fontes base do PDF não cobrem todo o Unicode.** → Nomes com caracteres fora da WinAnsi (por exemplo, emojis) são trocados por `?` antes de desenhar, em vez de falhar a emissão; um teste cobre isso.
