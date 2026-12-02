# ingresso-pdf Specification

## Purpose
Define o documento do ingresso gerado pela Emissão: o código impresso, o token assinado do QR Code e sua verificação, o PDF com os dados do ingresso e o carimbo de tempo da emissão, e o armazenamento imutável do PDF referenciado por `pdf_ref`.

## Requirements

### Requirement: Código do ingresso
A Emissão DEVE (MUST) gerar o código de cada ingresso com 12 caracteres do alfabeto Base32 de Crockford (`0123456789ABCDEFGHJKMNPQRSTVWXYZ`, sem `I`, `L`, `O` e `U`), agrupados de quatro em quatro e separados por hífen (`XXXX-XXXX-XXXX`), a partir de um gerador aleatório criptograficamente seguro.

#### Scenario: Formato do código
- **QUANDO** a Emissão gera um código de ingresso
- **ENTÃO** ele casa com `^[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}$`

#### Scenario: Códigos distintos
- **QUANDO** a Emissão gera 10.000 códigos
- **ENTÃO** nenhum se repete

### Requirement: Token assinado do QR Code
A Emissão DEVE (MUST) produzir, para cada ingresso, um `qr_token` no formato JWS compacto assinado com HMAC-SHA256 (`alg` `HS256`, `kid` `ingresso-v1`), cujo conteúdo traz o id do ingresso (`sub`), o código (`cod`), o id do evento (`evt`) e o instante da emissão em segundos (`iat`). A chave é o valor de `INGRESSO_TOKEN_SECRET` e nunca é gravada no banco, no PDF nem em logs.

#### Scenario: Token com os dados do ingresso
- **QUANDO** a Emissão gera o token de um ingresso emitido em `2026-12-01T15:30:05Z`
- **ENTÃO** a verificação do token com a mesma chave devolve o id do ingresso, o código, o id do evento e o instante `2026-12-01T15:30:05Z`

#### Scenario: Mesmo ingresso, mesmo token
- **QUANDO** a Emissão gera duas vezes o token do mesmo ingresso, com os mesmos dados
- **ENTÃO** os dois tokens são iguais

### Requirement: Token não pode ser forjado nem alterado
A verificação do `qr_token` DEVE (MUST) recusar o token cujo conteúdo ou assinatura foi alterado, o assinado com outra chave, o que usa outro algoritmo (inclusive `none`) e o malformado, sem devolver nenhum dado dele.

#### Scenario: Conteúdo alterado
- **QUANDO** o código dentro do conteúdo de um token válido é trocado e o token é remontado com a assinatura original
- **ENTÃO** a verificação recusa o token

#### Scenario: Assinado com outra chave
- **QUANDO** um token com os mesmos dados é assinado com outra chave de 32 bytes
- **ENTÃO** a verificação recusa o token

#### Scenario: Algoritmo none
- **QUANDO** o token traz `alg` `none` e nenhuma assinatura
- **ENTÃO** a verificação recusa o token

#### Scenario: Token malformado
- **QUANDO** o texto verificado não é um JWS compacto
- **ENTÃO** a verificação recusa o texto

### Requirement: Chave de assinatura obrigatória
A Emissão DEVE (MUST) recusar a subida, informando o nome da variável, quando `INGRESSO_TOKEN_SECRET` está ausente ou tem menos de 32 bytes em UTF-8, e quando `PDF_STORAGE_DIR` está ausente.

#### Scenario: Sem chave
- **QUANDO** a Emissão sobe sem `INGRESSO_TOKEN_SECRET`
- **ENTÃO** a subida falha com uma mensagem que cita `INGRESSO_TOKEN_SECRET`

#### Scenario: Chave curta
- **QUANDO** a Emissão sobe com `INGRESSO_TOKEN_SECRET` de 31 bytes
- **ENTÃO** a subida falha com uma mensagem que cita `INGRESSO_TOKEN_SECRET` e o mínimo de 32 bytes

#### Scenario: Sem diretório dos PDFs
- **QUANDO** a Emissão sobe sem `PDF_STORAGE_DIR`
- **ENTÃO** a subida falha com uma mensagem que cita `PDF_STORAGE_DIR`

### Requirement: Conteúdo do PDF do ingresso
A Emissão DEVE (MUST) gerar o ingresso como um PDF de uma página A4 com o nome do evento, a data e a hora do evento, o local, o setor, o assento, o nome do titular, o código do ingresso, o QR Code e o carimbo de tempo da emissão. Datas e horas aparecem no horário de Brasília (`America/Sao_Paulo`) no formato `dd/MM/yyyy HH:mm`. Em setor de pista, no lugar do assento aparece "Pista — sem assento marcado". O QR Code codifica exatamente o `qr_token` do ingresso.

#### Scenario: Ingresso de setor numerado
- **QUANDO** a Emissão gera o PDF do ingresso de "Festival de Verão", em `2027-01-15T22:00:00Z`, na "Arena Porto Alegre", setor "Cadeira Inferior", assento "Fila C, assento 12", titular "Maria Silva", código `7K3M-Q9TB-2XHR`
- **ENTÃO** o texto do PDF contém "Festival de Verão", "15/01/2027 19:00", "Arena Porto Alegre", "Cadeira Inferior", "Fila C, assento 12", "Maria Silva" e "7K3M-Q9TB-2XHR"
- **E** o PDF tem uma página

#### Scenario: Ingresso de pista
- **QUANDO** a Emissão gera o PDF de um ingresso sem assento
- **ENTÃO** o texto do PDF contém "Pista — sem assento marcado"

#### Scenario: QR Code legível
- **QUANDO** a página do PDF gerado é renderizada como imagem e o QR Code é lido
- **ENTÃO** o texto lido é igual ao `qr_token` devolvido para o ingresso
- **E** a verificação desse texto com a chave da Emissão aceita o token

### Requirement: Carimbo de tempo da emissão
O PDF DEVE (MUST) mostrar o instante da emissão do ingresso, com segundos, no horário de Brasília e em UTC (ISO 8601), e gravar esse instante como data de criação nos metadados do documento. O instante é o mesmo do `iat` do `qr_token`.

#### Scenario: Carimbo no documento
- **QUANDO** a Emissão gera o PDF de um ingresso emitido em `2026-12-01T15:30:05Z`
- **ENTÃO** o texto do PDF contém "Emitido em 01/12/2026 12:30:05 (horário de Brasília)" e "2026-12-01T15:30:05Z"
- **E** a data de criação nos metadados do PDF é `2026-12-01T15:30:05Z`

### Requirement: PDF armazenado e não regerado
A Emissão DEVE (MUST) gravar o PDF de cada ingresso em `PDF_STORAGE_DIR` como `<ingressoId>.pdf`, com escrita atômica (nenhum leitor vê um arquivo pela metade), e devolver o `pdf_ref` `<ingressoId>.pdf` junto com o `qr_token`. Quando o PDF do ingresso já existe, a Emissão DEVE devolver o mesmo `pdf_ref` sem gerar nem regravar o arquivo. A leitura pelo `pdf_ref` devolve os bytes gravados, e um `pdf_ref` que não é o nome de um PDF dentro de `PDF_STORAGE_DIR` é recusado.

#### Scenario: PDF gravado
- **QUANDO** a Emissão gera o documento de um ingresso
- **ENTÃO** o arquivo `<ingressoId>.pdf` existe em `PDF_STORAGE_DIR` e começa com `%PDF-`
- **E** o `pdf_ref` devolvido é `<ingressoId>.pdf`

#### Scenario: Segunda chamada não regera
- **QUANDO** a Emissão gera de novo o documento de um ingresso que já tem PDF
- **ENTÃO** ela devolve o mesmo `pdf_ref` e o mesmo `qr_token`
- **E** o conteúdo e a data de modificação do arquivo não mudam

#### Scenario: Leitura para o anexo
- **QUANDO** o PDF é lido pelo `pdf_ref` devolvido
- **ENTÃO** os bytes lidos são iguais aos do arquivo gravado

#### Scenario: Referência fora do diretório
- **QUANDO** a leitura recebe `../segredo.pdf` ou um nome que não termina em `.pdf`
- **ENTÃO** a leitura é recusada sem acessar o arquivo

#### Scenario: Falha na gravação
- **QUANDO** a gravação do PDF falha no meio
- **ENTÃO** nenhum `<ingressoId>.pdf` fica em `PDF_STORAGE_DIR`
- **E** uma nova chamada gera e grava o PDF normalmente
