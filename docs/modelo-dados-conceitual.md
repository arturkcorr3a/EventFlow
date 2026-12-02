# Modelo de Dados Conceitual — EventFlow

> Atende ao item do Pacote 2 "Descrição do Modelo de Dados Conceitual" e à história US-05: entidades e relacionamentos de cada serviço, cada um no seu banco, com as tabelas técnicas de outbox, eventos processados e chaves de idempotência.

## 1. Visão geral

O EventFlow é formado por cinco microsserviços, e cada serviço é o único dono do seu banco. Nenhum serviço lê ou grava no banco de outro: os dados atravessam as fronteiras por eventos no Kafka ou por chamadas de API.

No ciclo SDD descrito em [`processo-desenvolvimento-ia.md`](processo-desenvolvimento-ia.md), este modelo é o ponto de partida das propostas OpenSpec de cada módulo: as specs detalham o comportamento, e as migrações de cada serviço materializam as entidades descritas aqui.

| Item | Escolha |
|---|---|
| Estratégia de dados | Um banco por microsserviço, com dono único |
| Banco relacional | PostgreSQL |
| Chave-valor e cache | Redis |
| Provedor de identidade | Keycloak |
| Mensageria | Kafka, com Transactional Outbox e consumo idempotente |
| Serviços | Java com Spring Boot, um projeto por serviço em `services/<nome>/` |
| Diagramas | Mermaid, versionados neste documento |

| Serviço | Diretório | Banco | Responsabilidade sobre os dados |
|---|---|---|---|
| IAM | `services/iam/` | `iam_db` | Cadastro de usuários e organizadores, auditoria de credenciais |
| Inventário | `services/inventario/` | `inventario_db` | Eventos, setores, assentos, lotes e reservas |
| Checkout | `services/checkout/` | `checkout_db` | Pedidos, histórico de estados e pagamentos |
| Emissão | `services/emissao/` | `emissao_db` | Ingressos, notificações e validação de entrada |
| Telemetria | `services/telemetria/` | `telemetria_db` | Eventos de navegação e métricas agregadas |

O modelo é conceitual: mostra as entidades, os relacionamentos, os atributos que explicam as regras de negócio e as restrições que protegem essas regras. Os tipos são indicativos, e o esquema físico será definido nas migrações, que ficam no projeto de cada serviço. Os nomes de eventos Kafka citados vêm do backlog, e o contrato completo pertence à [estrutura de mensageria](estrutura-mensageria-kafka.md) (US-06).

Este documento descreve o modelo previsto e não afirma que os bancos já existam. A situação de cada item está na seção 13.

## 2. Propriedade dos dados

1. **Um dono por banco.** Só o serviço dono acessa seu banco, com credenciais próprias. Os cinco bancos podem ficar no mesmo servidor PostgreSQL do Docker Compose, desde que continuem separados e cada serviço só conheça as suas credenciais.
2. **Sem chave estrangeira entre bancos.** Uma referência a dado de outro serviço guarda apenas o identificador, sem integridade garantida pelo banco. Nos diagramas, essas referências aparecem com o comentário `ref` seguido do serviço dono.
3. **Identificadores gerados pelo dono.** As entidades usam UUID, gerado pelo serviço dono, para que possam ser citadas em eventos sem consulta ao banco de origem.
4. **Cópia por valor quando o dado precisa sobreviver.** Quem precisa de um dado alheio guarda uma cópia recebida por evento ou API. Preço, nome do evento e assento são copiados para o pedido e para o ingresso, pois o documento emitido não pode mudar se o cadastro mudar depois.
5. **Estado e evento na mesma transação.** Toda mudança de estado publicada no Kafka é gravada junto com a linha da outbox (seção 9.1).

As referências entre serviços são estas:

```mermaid
flowchart LR
    KC[(Keycloak)]
    IAM[IAM<br/>iam_db]
    INV[Inventário<br/>inventario_db]
    CHK[Checkout<br/>checkout_db]
    EMI[Emissão<br/>emissao_db]
    TEL[Telemetria<br/>telemetria_db]

    IAM -->|keycloak_id| KC
    INV -->|organizador_usuario_id<br/>cliente_id| IAM
    CHK -->|reserva_id<br/>evento_id, setor_id, assento_id| INV
    CHK -->|cliente_id| IAM
    EMI -->|pedido_id, item_pedido_id| CHK
    EMI -->|evento_id, assento_id| INV
    EMI -->|cliente_id, operador_id| IAM
    TEL -->|evento_id, setor_id| INV
    TEL -->|cliente_id, organizador_usuario_id| IAM
```

A seta aponta para o serviço dono do dado referenciado. São apenas identificadores lógicos, nunca acesso ao banco.

### 2.1 Por que um banco por serviço

- **Evolução independente**: cada serviço muda o próprio esquema sem coordenar com os demais, e a matriz da pipeline valida apenas os serviços alterados no PR.
- **Contrato explícito**: como os dados só cruzam a fronteira por eventos e APIs, a dependência entre serviços fica documentada em vez de escondida numa consulta.
- **Picos separados**: a leitura do catálogo e a ingestão de telemetria não disputam as mesmas tabelas e conexões da alocação de assentos.
- **Testes isolados**: nos testes de integração, cada serviço sobe só o banco de que depende, via Testcontainers.

## 3. Dono de cada entidade

| Entidade | Dono | Papel | Histórias |
|---|---|---|---|
| `USUARIO` | IAM | Perfil do usuário, ligado à conta no Keycloak | US-12, US-16 |
| `ORGANIZADOR` | IAM | Cadastro da produtora e sua aprovação | US-15 |
| `AUDITORIA_CREDENCIAL` | IAM | Registro somente inclusão dos eventos de credenciais | US-17 |
| `EVENTO` | Inventário | Evento vendido na plataforma | US-18, US-21 |
| `SETOR` | Inventário | Divisão do mapa, numerada ou de pista | US-19 |
| `FILA` | Inventário | Fila de um setor numerado | US-19 |
| `ASSENTO` | Inventário | Lugar marcado e seu estado | US-19, US-22, US-23 |
| `LOTE` | Inventário | Preço, quantidade e período de venda de um setor | US-20 |
| `RESERVA` | Inventário | Bloqueio temporário de lugares por 10 minutos | US-23, US-24, US-25 |
| `RESERVA_ITEM` | Inventário | Cada lugar de uma reserva | US-23 |
| `PEDIDO` | Checkout | Compra e sua máquina de estados | US-27, US-32 |
| `ITEM_PEDIDO` | Checkout | Cada lugar comprado, com preço copiado | US-27, US-34 |
| `HISTORICO_PEDIDO` | Checkout | Transições aceitas e rejeitadas do pedido | US-27 |
| `PAGAMENTO` | Checkout | Cada tentativa de pagamento | US-29, US-30 |
| `INGRESSO` | Emissão | Ingresso emitido, com token do QR Code e PDF | US-34, US-35 |
| `NOTIFICACAO` | Emissão | Envio de comprovante e suas tentativas | US-36 |
| `VALIDACAO_ENTRADA` | Emissão | Leitura de um ingresso na entrada do evento | Seção 12, ponto 3 |
| `EVENTO_REF`, `SETOR_REF` | Telemetria | Cópia local do evento e dos setores para os painéis | US-43 |
| `EVENTO_NAVEGACAO` | Telemetria | Evento bruto de navegação | US-41 |
| `METRICA_JANELA` | Telemetria | Agregados de um evento por janela de 1 minuto | US-42 |
| `METRICA_SETOR_JANELA` | Telemetria | Ocupação de um setor por janela de 1 minuto | US-42 |
| `OUTBOX` | Inventário, Checkout, Emissão | Eventos a publicar, cada um no banco do seu serviço | US-31 |
| `EVENTO_PROCESSADO` | Inventário, Checkout, Emissão, Telemetria | Mensagens já consumidas, cada uma no banco do seu serviço | US-32, US-34, US-42 |
| `CHAVE_IDEMPOTENCIA` | Checkout | Requisições HTTP de compra já recebidas | US-28 |

O acumulado de cada evento (US-42) é obtido somando as janelas de `METRICA_JANELA`, sem entidade própria. Se a consulta ficar lenta, uma tabela derivada pode ser criada sem mudar este modelo.

## 4. IAM

O Keycloak é o dono das credenciais e dos papéis RBAC (Cliente, Organizador, Operador e Admin), pois são eles que entram no JWT. O `iam_db` não guarda senha nem mantém uma segunda tabela de papéis, o que evita duas fontes de verdade. O banco interno do Keycloak pertence ao próprio Keycloak e fica fora deste modelo.

```mermaid
erDiagram
    USUARIO ||--o| ORGANIZADOR : "responde por"
    USUARIO |o--o{ AUDITORIA_CREDENCIAL : "é alvo de"

    USUARIO {
        uuid id PK
        uuid keycloak_id UK "ref Keycloak (sub do JWT)"
        text nome
        text email UK
        enum estado "ATIVO, BLOQUEADO"
        timestamptz criado_em
    }
    ORGANIZADOR {
        uuid id PK
        uuid usuario_id FK,UK "responsável"
        text razao_social
        text cnpj UK
        text contato
        enum estado "PENDENTE, APROVADO, SUSPENSO"
        timestamptz solicitado_em
        timestamptz decidido_em
    }
    AUDITORIA_CREDENCIAL {
        uuid id PK
        uuid usuario_id FK
        uuid keycloak_id "conta do evento no Keycloak"
        enum tipo "LOGIN, FALHA_LOGIN, LOGOUT, TROCA_SENHA, ALTERACAO_PAPEL, BLOQUEIO"
        inet ip
        jsonb detalhes
        timestamptz ocorrido_em
        text keycloak_evento_id UK "id do evento no Keycloak"
        timestamptz registrado_em
    }
```

| Regra | Como o modelo sustenta | História |
|---|---|---|
| O CNPJ não se repete | Restrição única em `ORGANIZADOR.cnpj` | US-15 |
| Aprovar atribui o papel Organizador; suspender o remove | `ORGANIZADOR.estado` muda junto com o papel no Keycloak. Como o papel vai no JWT, o Inventário bloqueia novas publicações sem consultar o IAM | US-15 |
| Conta bloqueada não entra nem renova a sessão | A habilitação da conta fica no Keycloak, que recusa o login e o refresh token; `USUARIO.estado` (`ATIVO`/`BLOQUEADO`) é a cópia gravada depois que o Keycloak muda, só para quem já tem perfil. Os papéis continuam só no Keycloak | US-16 |
| A auditoria é somente inclusão | `AUDITORIA_CREDENCIAL` só aceita `INSERT`: gatilhos recusam `UPDATE`, `DELETE` e `TRUNCATE`. Tirar a permissão do usuário de banco não bastaria, porque o serviço e o Flyway usam o mesmo usuário, dono da tabela | US-17 |
| Um evento do Keycloak gera no máximo um registro | Restrição única em `keycloak_evento_id`; a importação relê eventos sem duplicar | US-17 |
| A busca de auditoria filtra por usuário, tipo e período | `usuario_id`, `keycloak_id`, `tipo` e `ocorrido_em` são atributos próprios do registro; o e-mail informado fica em `detalhes` | US-17 |

Uma falha de login com e-mail desconhecido não tem usuário associado, então `AUDITORIA_CREDENCIAL.usuario_id` é opcional e o e-mail informado fica em `detalhes`. Os registros vêm dos eventos do próprio Keycloak, importados pelo IAM (US-17): `keycloak_id` identifica a conta mesmo quando ela ainda não tem `USUARIO` (o perfil só nasce no primeiro acesso a `/api/iam/me`), `keycloak_evento_id` garante a idempotência e `registrado_em` marca a importação. A posição de leitura de cada fonte de eventos fica numa tabela técnica, `auditoria_cursor`, fora do diagrama. O IAM não publica eventos de domínio no backlog atual, portanto não precisa de `OUTBOX`.

## 5. Inventário

Cada evento tem seu próprio mapa, formado pelos seus setores. O local não é reaproveitado entre eventos, então o estado do assento fica no próprio `ASSENTO`, sem uma entidade intermediária entre assento e evento.

```mermaid
erDiagram
    EVENTO ||--o{ SETOR : "é dividido em"
    SETOR ||--o{ FILA : "tem, se numerado"
    FILA ||--|{ ASSENTO : contém
    SETOR ||--o{ LOTE : "é vendido em"
    EVENTO ||--o{ RESERVA : recebe
    RESERVA ||--|{ RESERVA_ITEM : contém
    SETOR ||--o{ RESERVA_ITEM : "é reservado em"
    LOTE ||--o{ RESERVA_ITEM : "define preço de"
    ASSENTO |o--o{ RESERVA_ITEM : "é bloqueado por"

    EVENTO {
        uuid id PK
        uuid organizador_usuario_id "ref IAM (sub do JWT)"
        text nome
        text descricao
        text categoria
        timestamptz data_hora
        text local
        text cidade
        text imagem_url
        timestamptz abertura_vendas_em
        enum estado "RASCUNHO, PUBLICADO, ENCERRADO, CANCELADO"
    }
    SETOR {
        uuid id PK
        uuid evento_id FK
        text nome
        enum tipo "NUMERADO, PISTA"
        int capacidade
    }
    FILA {
        uuid id PK
        uuid setor_id FK
        text rotulo
        int ordem
    }
    ASSENTO {
        uuid id PK
        uuid fila_id FK
        text numero
        enum estado "LIVRE, RESERVADO, VENDIDO"
        int versao
    }
    LOTE {
        uuid id PK
        uuid setor_id FK
        text nome
        int ordem "sequência de entrada em venda"
        numeric preco
        int quantidade
        int quantidade_disponivel
        timestamptz inicio_venda
        timestamptz fim_venda
    }
    RESERVA {
        uuid id PK
        uuid evento_id FK
        uuid cliente_id "ref IAM"
        enum estado "ATIVA, CONFIRMADA, EXPIRADA, CANCELADA"
        timestamptz criada_em
        timestamptz expira_em "criada_em + 10 minutos"
        timestamptz encerrada_em
    }
    RESERVA_ITEM {
        uuid id PK
        uuid reserva_id FK
        uuid setor_id FK
        uuid lote_id FK
        uuid assento_id FK "vazio em setor de pista"
        numeric preco_unitario
    }
```

Cada `RESERVA_ITEM` representa um lugar. Em setor numerado o item aponta para o assento; em setor de pista o item não tem assento e a reserva de três lugares gera três itens. Assim, reserva, pedido e ingresso seguem a mesma regra: um item, um lugar, um ingresso.

| Regra | Como o modelo sustenta | História |
|---|---|---|
| Zero overselling em setor numerado | `ASSENTO` só passa de `LIVRE` a `RESERVADO` por escrita condicional ao estado atual. A reserva grava todos os assentos em uma transação, e se algum não estiver livre, nada é gravado | US-23 |
| Zero overselling em setor de pista | `LOTE.quantidade_disponivel` é decrementada atomicamente e tem restrição `>= 0`. É o único contador: a soma dos lotes não passa de `SETOR.capacidade`, então o setor também não excede | US-20, US-23 |
| A soma dos lotes não passa da capacidade do setor | Validada ao criar ou alterar um `LOTE` | US-20 |
| Lotes entram em venda em sequência | `LOTE.ordem`, junto com `quantidade_disponivel` e o período de venda, define qual lote está vigente | US-20 |
| Expiração estrita, mesmo com reinício do serviço | `RESERVA.expira_em` é persistido no PostgreSQL. O worker de expiração busca reservas `ATIVA` vencidas, sem depender de temporizador em memória | US-24 |
| Devolução atômica | Em uma transação: a `RESERVA` muda de estado, os assentos voltam a `LIVRE`, `LOTE.quantidade_disponivel` é reposta usando `RESERVA_ITEM.lote_id` e a `OUTBOX` recebe o evento | US-24, US-25 |
| Pagamento tardio não reativa reserva | `EXPIRADA` e `CANCELADA` são estados finais de `RESERVA` | US-24 |
| Só o dono cancela a reserva | `RESERVA.cliente_id` é comparado ao `sub` do JWT | US-25 |
| O Organizador só altera os próprios eventos | `EVENTO.organizador_usuario_id` é comparado ao `sub` do JWT | US-14 |

O PostgreSQL é a garantia final contra sobre-venda. Se a US-23 adotar também um lock no Redis, ele serve para reduzir a disputa no banco, sem substituir essas restrições.

Tabelas técnicas deste serviço: `OUTBOX` (`event.published`, `reservation.created`, `reservation.expired`, `reservation.cancelled`) e `EVENTO_PROCESSADO` (consumo de `order.paid`, que confirma a reserva e marca os assentos como `VENDIDO`).

## 6. Checkout

```mermaid
erDiagram
    PEDIDO ||--|{ ITEM_PEDIDO : contém
    PEDIDO ||--|{ HISTORICO_PEDIDO : registra
    PEDIDO ||--o{ PAGAMENTO : "é pago por"

    PEDIDO {
        uuid id PK
        uuid cliente_id "ref IAM"
        text cliente_nome "cópia"
        text cliente_email "cópia"
        uuid reserva_id UK "ref Inventário"
        uuid evento_id "ref Inventário"
        text evento_nome "cópia"
        timestamptz evento_data_hora "cópia"
        text evento_local "cópia"
        enum estado "CRIADO, RESERVADO, AGUARDANDO, PAGO, EXPIRADO"
        numeric valor_total
        timestamptz expira_em "cópia da reserva"
        int versao
        timestamptz criado_em
    }
    ITEM_PEDIDO {
        uuid id PK
        uuid pedido_id FK
        uuid setor_id "ref Inventário"
        text setor_nome "cópia"
        uuid assento_id "ref Inventário, vazio em pista"
        text assento_rotulo "cópia"
        numeric preco_unitario "cópia"
    }
    HISTORICO_PEDIDO {
        uuid id PK
        uuid pedido_id FK
        enum estado_origem
        enum estado_destino
        boolean aceita "false em transição rejeitada"
        text motivo
        timestamptz ocorrido_em
    }
    PAGAMENTO {
        uuid id PK "também Idempotency-Key e referencia da cobrança"
        uuid pedido_id FK
        enum estado "PENDENTE, APROVADO, RECUSADO, FALHA, ESTORNO_PENDENTE, ESTORNADO"
        numeric valor
        text gateway_transacao_id UK "ref gateway"
        text motivo_recusa
        timestamptz iniciado_em
        timestamptz concluido_em
        timestamptz estornado_em
    }
```

| Regra | Como o modelo sustenta | História |
|---|---|---|
| O pedido segue a máquina de estados | `PEDIDO.estado` só muda pelas transições permitidas, e `PEDIDO.versao` evita que duas atualizações concorrentes se sobreponham. `PAGO` e `EXPIRADO` são finais | US-27 |
| Toda transição fica registrada | Cada transição grava `HISTORICO_PEDIDO` na mesma transação; uma transição rejeitada é gravada com `aceita = false` | US-27, US-32 |
| Uma reserva gera um só pedido | Restrição única em `PEDIDO.reserva_id` | US-28 |
| Recusa permite nova tentativa | Um pedido tem vários `PAGAMENTO`, um por tentativa | US-30 |
| Sem cobrança duplicada | Restrição única parcial: no máximo um `PAGAMENTO` `APROVADO` e no máximo um `PENDENTE` por pedido | US-28, US-30 |
| O webhook repetido tem efeito único | O identificador do webhook é gravado em `EVENTO_PROCESSADO` na transação que atualiza o `PAGAMENTO` | US-29, US-30 |
| Aprovação tardia é devolvida | A aprovação que o pedido não aceita (depois de `expira_em` menos 10 s, pedido `EXPIRADO` ou tentativa já em `FALHA`) leva o `PAGAMENTO` a `ESTORNO_PENDENTE` na mesma transação que grava a rejeição no histórico; o worker de estorno o leva a `ESTORNADO` | US-30 |

As cópias em `PEDIDO` e `ITEM_PEDIDO` existem porque a Emissão não acessa outros bancos: `order.paid` precisa levar esses dados para o ingresso e para o e-mail (requisito de contrato para a US-06).

Tabelas técnicas deste serviço: `OUTBOX` (eventos de transição do pedido, incluindo `order.paid`), `EVENTO_PROCESSADO` (eventos `reservation.*` e webhooks) e `CHAVE_IDEMPOTENCIA`.

`PAGAMENTO` foi implementado na US-30 (`V6__pagamento.sql`; decisões no [`design.md`](../openspec/changes/archive/2026-12-02-us-30-pagar-pedido/design.md)). Cada tentativa nasce `PENDENTE` com o `valor_total` do pedido; o `id` é a `Idempotency-Key` e a `referencia` da cobrança no gateway. `FALHA` é decidida pelo Checkout quando o gateway responde erro ou não pode ser contatado (nada foi cobrado). Os estados `ESTORNO_PENDENTE` e `ESTORNADO` foram acrescentados para a compensação da corrida (seção 12, ponto 1). O número do cartão não é gravado.

### 6.1 Máquina de estados do pedido

Implementada na US-27; os motivos `RESERVA_EXPIRADA` e `RESERVA_CANCELADA` são aplicados pelo consumidor de `inventario.reservas` da US-32, e os motivos de pagamento, pelo pagamento e pelo webhook da US-30. Cada transição é pedida por um motivo, que define o destino; o motivo é gravado em `HISTORICO_PEDIDO.motivo` e vai no `payload` do evento.

```mermaid
stateDiagram-v2
    [*] --> CRIADO: POST /api/checkout/pedidos
    CRIADO --> RESERVADO: RESERVA_CONFIRMADA
    RESERVADO --> AGUARDANDO: PAGAMENTO_INICIADO
    AGUARDANDO --> PAGO: PAGAMENTO_APROVADO (até expira_em - 10 s)
    AGUARDANDO --> RESERVADO: PAGAMENTO_RECUSADO (antes de expira_em)
    AGUARDANDO --> RESERVADO: PAGAMENTO_FALHOU (antes de expira_em)
    RESERVADO --> EXPIRADO: RESERVA_EXPIRADA
    AGUARDANDO --> EXPIRADO: RESERVA_EXPIRADA
    RESERVADO --> EXPIRADO: RESERVA_CANCELADA
    AGUARDANDO --> EXPIRADO: RESERVA_CANCELADA
    PAGO --> [*]
    EXPIRADO --> [*]
```

| Motivo | Quem dispara | Evento na `OUTBOX` |
|---|---|---|
| `RESERVA_CONFIRMADA` | Criação do pedido, depois de o Inventário confirmar que a reserva está `ATIVA`, no prazo e é do cliente (US-27) | `order.status-changed` |
| `PAGAMENTO_INICIADO` | Início do pagamento (US-30), só com mais de 60 s até `expira_em`; fora disso o pagamento é recusado antes de qualquer transição | `order.status-changed` |
| `PAGAMENTO_APROVADO` | Webhook de aprovação (US-30); rejeitado depois de `expira_em` menos a margem de confirmação (10 s no fluxo de pagamento), e a tentativa vai a estorno | `order.paid` |
| `PAGAMENTO_RECUSADO` | Webhook de recusa (US-30); rejeitado a partir de `expira_em` | `order.status-changed` |
| `PAGAMENTO_FALHOU` | Erro do gateway na cobrança: resposta `5xx` ou `4xx`, conexão recusada (US-30); rejeitado a partir de `expira_em` | `order.status-changed` |
| `RESERVA_EXPIRADA` | `reservation.expired` (US-32) | `order.status-changed` |
| `RESERVA_CANCELADA` | `reservation.cancelled` (US-32). Não há estado `Cancelado`: o pedido vai a `EXPIRADO`, e o motivo distingue o cancelamento da expiração (seção 12, ponto 2) | `order.status-changed` |

`CRIADO` só existe dentro da transação de criação: o pedido é gravado já `RESERVADO`, e a linha `CRIADO` → `RESERVADO` fica no histórico. Qualquer outro par de estado e motivo, inclusive a partir de `PAGO` e `EXPIRADO`, é rejeitado: grava `HISTORICO_PEDIDO` com `aceita = false` e o motivo tentado, registra um aviso no log e não muda o pedido nem grava evento. `ITEM_PEDIDO.assento_rotulo` fica vazio por enquanto, porque o Inventário não expõe o rótulo do assento ao cliente (ver o `design.md` da US-27).

## 7. Emissão

```mermaid
erDiagram
    INGRESSO ||--o{ VALIDACAO_ENTRADA : "é lido em"

    INGRESSO {
        uuid id PK
        uuid pedido_id "ref Checkout"
        uuid item_pedido_id "ref Checkout"
        uuid evento_id "ref Inventário"
        uuid assento_id "ref Inventário, vazio em pista"
        uuid cliente_id "ref IAM"
        text codigo UK
        text evento_nome "cópia"
        timestamptz evento_data_hora "cópia"
        text evento_local "cópia"
        text setor_nome "cópia"
        text assento_rotulo "cópia"
        text titular_nome "cópia"
        text qr_token "token assinado"
        text pdf_ref "localização do PDF gerado"
        enum estado "EMITIDO, UTILIZADO"
        timestamptz emitido_em "carimbo de tempo"
    }
    NOTIFICACAO {
        uuid id PK
        uuid pedido_id "ref Checkout"
        enum canal "EMAIL"
        text destinatario
        enum estado "PENDENTE, ENVIADA, FALHA"
        int tentativas
        text ultimo_erro
        timestamptz enviada_em
    }
    VALIDACAO_ENTRADA {
        uuid id PK
        uuid ingresso_id FK
        uuid operador_id "ref IAM"
        enum resultado "ACEITA, RECUSADA"
        text motivo
        timestamptz validado_em
    }
```

| Regra | Como o modelo sustenta | História |
|---|---|---|
| Reprocessar `order.paid` não duplica ingresso | Restrição única em (`pedido_id`, `item_pedido_id`), além de `EVENTO_PROCESSADO`. O item representa um lugar, então a regra vale também para pista, onde não há assento | US-34 |
| Nenhum assento tem dois ingressos | Restrição única parcial em (`evento_id`, `assento_id`) quando há assento. É a última barreira contra sobre-venda, e o conflito deve gerar alerta em vez de ingresso | US-49 |
| O QR Code não pode ser forjado | `qr_token` é um JWS assinado com HMAC-SHA256 (`HS256`) sobre o id do ingresso, o código, o evento e `emitido_em`. A chave (`INGRESSO_TOKEN_SECRET`, no mínimo 32 bytes) fica na configuração do serviço, nunca no banco nem no PDF | US-35 |
| O PDF não é regerado | `pdf_ref` é o nome do arquivo (`<ingresso_id>.pdf`) no volume `ingressos-pdf`, gravado uma única vez; uma nova emissão do mesmo ingresso devolve o mesmo arquivo | US-35 |
| Um pedido não gera e-mails duplicados | Restrição única em (`pedido_id`, `canal`) | US-36 |
| Falha do servidor de e-mail não afeta a compra | `NOTIFICACAO` guarda estado, `tentativas` e `ultimo_erro`, permitindo retentar sem envolver o Checkout | US-36 |
| Um ingresso entra uma só vez | Restrição única parcial: no máximo uma `VALIDACAO_ENTRADA` `ACEITA` por ingresso. Leituras recusadas continuam registradas | Seção 12, ponto 3 |

`NOTIFICACAO.canal` começa só com `EMAIL`, o único canal com história no backlog. O atributo já acomoda os demais canais previstos em REC-15. A atualização de tela por WebSocket (US-37) também é responsabilidade da Emissão, mas não é persistida: o serviço repassa os eventos, e a SPA busca o estado atual ao reconectar.

Tabelas técnicas deste serviço: `OUTBOX` (`ticket.issued`) e `EVENTO_PROCESSADO` (consumo de `order.paid` e `ticket.issued`).

## 8. Telemetria

A Telemetria só recebe dados e nunca decide regra de negócio. Por isso, seu banco pode ser reconstruído a partir dos tópicos enquanto a retenção do Kafka permitir.

```mermaid
erDiagram
    EVENTO_REF ||--|{ SETOR_REF : possui
    EVENTO_REF ||--o{ EVENTO_NAVEGACAO : recebe
    EVENTO_REF ||--o{ METRICA_JANELA : agrega
    SETOR_REF ||--o{ METRICA_SETOR_JANELA : agrega

    EVENTO_REF {
        uuid evento_id PK "ref Inventário"
        uuid organizador_usuario_id "cópia"
        text nome "cópia"
    }
    SETOR_REF {
        uuid setor_id PK "ref Inventário"
        uuid evento_id FK
        text nome "cópia"
        int capacidade "cópia"
    }
    EVENTO_NAVEGACAO {
        uuid id PK
        uuid evento_id "ref Inventário (sem FK física para evento_ref)"
        text sessao_id
        uuid cliente_id "ref IAM, vazio se anônimo"
        enum tipo "VISUALIZACAO_EVENTO, SELECAO_ASSENTO, INICIO_CHECKOUT"
        uuid setor_id "opcional; preenchido em SELECAO_ASSENTO"
        timestamptz ocorrido_em
    }
    METRICA_JANELA {
        uuid evento_id PK,FK
        timestamptz janela_inicio PK
        int visitas
        int ingressos_vendidos
        numeric receita
        int reservas_criadas
        int reservas_expiradas
        int reservas_canceladas
        int pedidos_pagos
    }
    METRICA_SETOR_JANELA {
        uuid setor_id PK,FK
        timestamptz janela_inicio PK
        int lugares_vendidos
    }
```

| Regra | Como o modelo sustenta | História |
|---|---|---|
| Reprocessar eventos não duplica os totais | O incremento da janela e a linha em `EVENTO_PROCESSADO` são gravados na mesma transação | US-42 |
| Os agregados ficam para consulta histórica | `METRICA_JANELA` e `METRICA_SETOR_JANELA` são persistidas por janela de 1 minuto | US-42 |
| Conversão e ocupação são calculadas | Conversão vem de `pedidos_pagos` sobre `visitas`; ocupação vem de `lugares_vendidos` acumulados sobre `SETOR_REF.capacidade` | US-42, US-43 |
| O Organizador vê só os próprios eventos | `EVENTO_REF.organizador_usuario_id` é comparado ao `sub` do JWT | US-43 |

`EVENTO_REF` e `SETOR_REF` são preenchidas por `event.published`, que precisa levar os setores e a capacidade (requisito de contrato para a US-06).

A API de coleta publica a navegação direto no Kafka, sem gravar em banco. Como não há escrita dupla, esse caminho dispensa outbox: a perda eventual de um clique é aceitável e a coleta não pode atrasar a navegação (US-41).

As métricas operacionais do painel de US-44 (latência, erros, lag e DLQ) não pertencem a este banco: ficam na ferramenta de monitoramento definida naquela história.

Tabela técnica deste serviço: `EVENTO_PROCESSADO`, para os tópicos de domínio e de navegação.

## 9. Tabelas técnicas

Estas tabelas têm a mesma estrutura em cada banco que as usa, mas não são compartilhadas: cada serviço tem a sua.

| Serviço | `OUTBOX` | `EVENTO_PROCESSADO` | `CHAVE_IDEMPOTENCIA` |
|---|---|---|---|
| IAM | Não | Não | Não |
| Inventário | Sim | Sim | Não |
| Checkout | Sim | Sim | Sim |
| Emissão | Sim | Sim | Não |
| Telemetria | Não | Sim | Não |

```mermaid
erDiagram
    OUTBOX {
        uuid id PK "vira o id da mensagem"
        bigint sequencia UK "ordem de gravação"
        text agregado_tipo
        uuid agregado_id "chave de partição"
        text tipo_evento
        jsonb payload
        timestamptz criado_em
        timestamptz publicado_em "vazio enquanto pendente"
    }
    EVENTO_PROCESSADO {
        text consumidor PK
        text evento_id PK "id da mensagem ou do webhook"
        text origem "tópico ou webhook"
        timestamptz processado_em
    }
    CHAVE_IDEMPOTENCIA {
        uuid cliente_id PK "ref IAM"
        text operacao PK "CRIAR_PEDIDO, PAGAR_PEDIDO"
        text chave PK "valor do cabeçalho"
        text hash_corpo
        enum estado "EM_PROCESSAMENTO, CONCLUIDA"
        int status_http
        jsonb corpo_resposta
        timestamptz criada_em
        timestamptz expira_em "criada_em + 24 horas"
    }
```

### 9.1 `OUTBOX`

Resolve a escrita dupla entre banco e Kafka (US-31). A linha é gravada na mesma transação da mudança de estado. Um worker lê as linhas com `publicado_em` vazio, em ordem de `sequencia`, publica no Kafka e preenche `publicado_em`. Se o Kafka cair, as linhas continuam pendentes e nada se perde. A contagem de pendentes alimenta o painel operacional (US-44).

O worker pode publicar a mesma linha duas vezes, se cair entre publicar e marcar. Por isso a entrega é "ao menos uma vez" e todo consumidor precisa da `EVENTO_PROCESSADO`.

### 9.2 `EVENTO_PROCESSADO`

Garante o consumo idempotente. O `OUTBOX.id` viaja na mensagem e é o `evento_id` do consumidor. Na transação que aplica o efeito, o consumidor insere a linha; se a chave já existir, a mensagem já foi tratada e é descartada. Efeito e registro são gravados juntos, então uma falha entre os dois não é possível.

`consumidor` é o nome do grupo de consumo (`checkout`, `inventario`, `telemetria`) e `origem`, o tópico. O webhook de pagamento do Checkout (US-30) grava o `webhookId` com `consumidor = 'checkout'` e `origem = 'webhook'`, na transação que atualiza o `PAGAMENTO` e o pedido. A linha também é gravada quando a mensagem é tratada sem efeito, como um `reservation.expired` de reserva sem pedido ou um `order.paid` em conflito com a reserva (seção 12, ponto 1), para que a repetição seja reconhecida. Tipos de evento que o consumidor não trata não geram linha.

As linhas só podem ser apagadas depois de vencida a retenção dos tópicos, pois uma mensagem ainda reprocessável precisa continuar sendo reconhecida.

### 9.3 `CHAVE_IDEMPOTENCIA`

Implementa o cabeçalho `Idempotency-Key` nas rotas de criação de pedido e de pagamento (US-28). A chave fica no PostgreSQL, e não no Redis, para que sua conclusão seja gravada na mesma transação do pedido ou do pagamento. O estado `EM_PROCESSAMENTO` é confirmado antes da execução, para que uma requisição simultânea o enxergue. Cada caso da história corresponde a um estado da linha:

| Situação | Resposta |
|---|---|
| Chave nova | Grava `EM_PROCESSAMENTO`, executa e conclui com `status_http` e `corpo_resposta` |
| Chave `CONCLUIDA` e mesmo `hash_corpo` | Devolve a resposta original sem reexecutar |
| Chave existente e `hash_corpo` diferente | 422 |
| Chave `EM_PROCESSAMENTO` e requisição simultânea | 409 |

Passado `expira_em`, a chave é ignorada e removida por uma rotina de limpeza.

Decisões da implementação no Checkout (US-28):

- **Escopo:** a chave vale por cliente (`sub` do token) e operação; o mesmo valor em outro cliente ou na outra operação é outra chave. `hash_corpo` é o SHA-256 da requisição já interpretada (corpo e, na US-30, o `pedidoId` do caminho), não dos bytes enviados.
- **O que é gravado:** só respostas de sucesso. `corpo_resposta` é o JSON devolvido na primeira resposta; a `Location` não é gravada e é refeita a partir do `id` do corpo.
- **Falha da execução:** a linha `EM_PROCESSAMENTO` é apagada, para que a nova tentativa execute de novo; nada do efeito ficou gravado, porque a conclusão está na transação do pedido.
- **Instância que caiu:** uma linha `EM_PROCESSAMENTO` há mais de 60 segundos (configurável) pode ser retomada por uma repetição com o mesmo corpo. `criada_em` serve de marca da reserva: a conclusão e a liberação só valem enquanto a linha mantém a marca de quem a reservou.

Decisão da implementação no pagamento (US-30, design D7): a chave `PAGAR_PEDIDO` é concluída na transação que grava a resposta síncrona do gateway (cobrança aceita ou timeout), e não na que grava o `PAGAMENTO` e move o pedido a `AGUARDANDO`, nem depois do webhook. Assim um erro do gateway libera a chave (o pedido volta a `RESERVADO`) e a repetição executa de novo; com a cobrança aceita, a repetição recebe o mesmo `202` antes mesmo de o resultado chegar.

## 10. Dados em Redis

O Redis guarda dados de vida curta. Cada serviço só usa as chaves com o seu prefixo, mantendo no Redis a mesma regra de dono único dos bancos.

| Dono | Chave | Conteúdo | Validade | Fonte de verdade |
|---|---|---|---|---|
| IAM | `iam:refresh:<hash>` | JSON `{refreshToken, sub}`: o refresh token do Keycloak e o usuário da sessão. `<hash>` é o SHA-256 do valor do cookie de sessão, que não é gravado | TTL igual ao `refresh_expires_in` do Keycloak (até 30 min sem renovação, no máximo 10 h); trocada a cada renovação e removida no logout | O próprio Redis (US-13) |
| Inventário | `inventario:catalogo:*` | Catálogo e disponibilidade por setor | Invalidado por eventos | `inventario_db` (US-21) |

O refresh token é o único dado cuja fonte de verdade é o Redis: se ele for perdido, o usuário apenas faz login de novo. Um eventual lock de assento (US-23) também usaria o prefixo `inventario:`.

## 11. Exigências do enunciado

| Exigência do enunciado | Onde é atendida |
|---|---|
| Zero overselling | Seção 5, pelas restrições de `ASSENTO` e `LOTE`; seção 7, pela restrição de assento em `INGRESSO` |
| Expiração estrita de reservas em 10 minutos | Seção 5, por `RESERVA.expira_em` persistido e pela devolução em uma transação |
| Máquina de estados do pedido | Seção 6, por `PEDIDO.estado` e `HISTORICO_PEDIDO` |
| Escrita dupla (Dual-Write) | Seção 9.1, `OUTBOX` |
| Idempotência no consumo | Seção 9.2, `EVENTO_PROCESSADO` |
| `Idempotency-Key` em cabeçalhos HTTP | Seção 9.3, `CHAVE_IDEMPOTENCIA` |
| Refresh tokens em chave-valor | Seção 10 |
| Auditoria de credenciais e gestão de organizadores | Seção 4 |
| Ingressos em PDF com carimbo de tempo e QR Code | Seção 7, `INGRESSO` |
| Ingestão e agregação contínua de eventos | Seção 8 |

As restrições deste modelo são verificadas pelos testes de integração do estágio 4 da pipeline, com Testcontainers, que cobrem alocação concorrente, expiração, relay do Outbox e consumo idempotente (US-47).

## 12. Decisões pendentes

Estes pontos não foram resolvidos pelo backlog e precisam de decisão do grupo. O modelo acima adota a opção indicada em cada um. Os pontos 1 e 2 foram decididos na US-32, e a compensação do ponto 1, na US-30. Uma decisão que mude o modelo atualiza este documento no mesmo PR, conforme a definição de pronto.

| # | Ponto | Situação no modelo | Decisão necessária |
|---|---|---|---|
| 1 | **Pagamento aprovado em corrida com a expiração.** Se o gateway aprova depois que o Inventário expirou a reserva, mas antes de o Checkout consumir `reservation.expired`, o pedido vai a `PAGO`, que é final, enquanto os assentos já voltaram à venda. | Em setor numerado, a restrição de assento em `INGRESSO` impede dois ingressos para o mesmo lugar, mas um dos compradores fica pago sem ingresso. Em setor de pista não há essa barreira, e a venda pode exceder a capacidade. | **Decidido na US-32 (só detecção):** o Inventário só confirma a reserva e marca os assentos `VENDIDO` ao consumir `order.paid` se a reserva estiver `ATIVA` e no prazo; caso contrário não vende de novo, registra o conflito (log `WARN` e a métrica `eventflow_reserva_pagamento_conflito_total`) e conclui a mensagem. No Checkout, o `reservation.expired` que chega a um pedido `PAGO` fica no histórico com `aceita = false`. A compensação (estorno, ou confirmar a reserva antes de cobrar) fica para a US-30. **Decidido na US-30 (prevenir e estornar, [design D1 a D3](../openspec/changes/archive/2026-12-02-us-30-pagar-pedido/design.md)):** o pagamento só começa até 60 s antes de `expira_em`; a aprovação só leva o pedido a `PAGO` até 10 s antes, e a tardia (ou de pedido já `EXPIRADO`) é rejeitada no histórico e estornada por um worker (`PAGAMENTO` em `ESTORNO_PENDENTE` → `ESTORNADO`); o Inventário julga o prazo pelo `pagoEm` do `order.paid`, então um pagamento feito no prazo e entregue com atraso pequeno é confirmado. Resta o caso de o `order.paid` chegar depois de a reserva ser liberada (Kafka ou relay parados por mais que a margem): detectado como na US-32, sem evento de volta ao Checkout, com estorno manual. Descartado: confirmar a reserva no Inventário antes de cobrar. |
| 2 | **Cancelamento da reserva sem estado no pedido.** A US-32 pede que o pedido reflita o cancelamento, mas a máquina de estados da US-27 e do enunciado não tem `Cancelado`. | `PEDIDO` mantém os cinco estados do enunciado. | **Decidido na US-32:** `reservation.cancelled` leva o pedido a `EXPIRADO` com o motivo `RESERVA_CANCELADA` (histórico e `order.status-changed`); não há estado novo. |
| 3 | **Validação de entrada sem história.** O checklist da US-05 pede a entidade, mas nenhuma história do backlog descreve esse fluxo. | `VALIDACAO_ENTRADA` foi modelada de forma mínima, na Emissão, que é dona do ingresso. | Criar a história ou retirar a entidade do modelo. |
| 4 | **Ordem entre reserva e pedido.** O backlog não diz qual nasce primeiro. | A reserva nasce primeiro e o pedido guarda `reserva_id`, como no enunciado ("consome reservas do Inventário"). | Confirmar nas US-04 e US-06. |
| 5 | **Armazenamento do PDF.** A US-35 pede que o PDF seja guardado, sem dizer onde. | `INGRESSO.pdf_ref` guarda apenas a localização. | Decidido na US-35: volume Docker `ingressos-pdf` (`PDF_STORAGE_DIR`), como na arquitetura C4, sem armazenamento de objetos; `pdf_ref` é relativo ao diretório. |

## 13. Estado atual

| Item | Situação |
|---|---|
| Bancos por serviço e credenciais separadas | Implementado no [`docker-compose.yml`](../docker-compose.yml) (US-09): um banco e um usuário por serviço, mais o `keycloak_db`, criados por [`infra/postgres/init-databases.sh`](../infra/postgres/init-databases.sh), com `CONNECT` revogado de `PUBLIC` |
| Migrações das entidades de domínio | Inventário: `EVENTO` (US-18), `SETOR`, `FILA` e `ASSENTO` (US-19), `LOTE` (US-20) e `RESERVA` e `RESERVA_ITEM` (US-23). Demais serviços: não implementado |
| Tabelas técnicas (`OUTBOX`, `EVENTO_PROCESSADO`, `CHAVE_IDEMPOTENCIA`) | `OUTBOX` do Inventário (US-18) e do Checkout (US-31, `V2__outbox.sql`, mesma estrutura). `EVENTO_PROCESSADO` da Telemetria (US-41), do Checkout (US-32, `V5__evento_processado.sql`, consumo de `reservation.*` e, desde a US-30, os webhooks de pagamento) e do Inventário (US-32, `V8__evento_processado.sql`, consumo de `order.paid`). As demais: não implementado |
| Refresh tokens no Redis | Implementado no IAM (US-13): `iam:refresh:<hash>`, conforme a seção 10 |
| Auditoria de credenciais | Implementado no IAM (US-17): `auditoria_credencial` somente inclusão e `auditoria_cursor` (`V4__auditoria_credencial.sql`), conforme a seção 4 |
| Cache do catálogo no Redis | Implementado no Inventário (US-21): chaves `inventario:catalogo:*` |
| `ORGANIZADOR` | Implementado no IAM (US-15): tabela `organizador` (`V3__organizador.sql`), com `cnpj` e `usuario_id` únicos e o CNPJ guardado sem máscara (numérico ou alfanumérico). O estado muda junto com o papel `ORGANIZADOR` no Keycloak |
| `USUARIO.estado` | Usado no IAM (US-16): o bloqueio e o desbloqueio pelo Admin gravam `BLOQUEADO` e `ATIVO` depois de mudar a conta no Keycloak; sem migração nova (a coluna vem da `V2__usuario.sql`) |
| Documento do `INGRESSO` | Implementado na Emissão (US-35), sem tabela: código, `qr_token` assinado e PDF em `PDF_STORAGE_DIR`, gerados pelo caso de uso que a US-34 vai chamar ao criar o `INGRESSO`. O carimbo de tempo é o `emitido_em` impresso no PDF, nos metadados e no `iat` do token, sem autoridade de tempo externa |
| Ingestão na Telemetria (`EVENTO_REF`, `SETOR_REF`, `EVENTO_NAVEGACAO`, `EVENTO_PROCESSADO`) | Implementada na Telemetria (US-41): `V2__ingestao_telemetria.sql`, incluindo `setor_id` anulável em `evento_navegacao` e sem FK física para `evento_ref` devido à independência de ordem entre os tópicos Kafka |
| Agregação na Telemetria (`METRICA_JANELA`, `METRICA_SETOR_JANELA`) | Implementada na Telemetria (US-42): `V3__metricas_telemetria.sql`, com upsert atômico por janela de 1 minuto na mesma transação de `evento_processado` e `evento_id` em `metrica_setor_janela` (sem FK física para suportar eventos fora de ordem entre tópicos) |
| `PEDIDO`, `ITEM_PEDIDO` e `HISTORICO_PEDIDO` | Implementados no Checkout (US-27): `V3__pedido.sql`, com `reserva_id` único, `versao` e a máquina de estados da seção 6.1. `assento_rotulo` ainda sem fonte no Inventário |
| `CHAVE_IDEMPOTENCIA` | Implementada no Checkout (US-28): `V4__chave_idempotencia.sql`, com chave `(cliente_id, operacao, chave)`, índice em `expira_em` e as decisões da seção 9.3; aplicada à criação de pedido e, desde a US-30, ao pagamento |
| `PAGAMENTO` | Implementado no Checkout (US-30): `V6__pagamento.sql`, com os estados de estorno, `gateway_transacao_id` único, índices únicos parciais (no máximo um `PENDENTE` e um `APROVADO` por pedido) e índice das `ESTORNO_PENDENTE` para o worker de estorno |
| Contrato dos eventos citados | Definido em [`estrutura-mensageria-kafka.md`](estrutura-mensageria-kafka.md) (US-06) |
| Decisões da seção 12 | Pontos 1 e 2 decididos na US-32 (corrida detectada; cancelamento leva o pedido a `EXPIRADO` com `RESERVA_CANCELADA`) e compensação do ponto 1 na US-30 (prazos de início e de aprovação, estorno e prazo pelo `pagoEm` no Inventário). Ponto 5 decidido na US-35. Pontos 3 e 4 pendentes |

A implementação é feita pelas histórias dos épicos E1 a E8 no Trello. Este documento deve ser atualizado nos Pacotes 3 e 4 para refletir os esquemas reais.

## 14. Relação com os demais documentos

Este documento é item de configuração e segue o fluxo de [`processo-gcs.md`](processo-gcs.md). Por ser uma história de documentação do épico E0, a US-05 não passa pelo OpenSpec, conforme [`processo-desenvolvimento-ia.md`](processo-desenvolvimento-ia.md). As specs de `openspec/specs/<modulo>/spec.md` e as migrações devem permanecer coerentes com este modelo. A [`pipeline-desenvolvimento.md`](pipeline-desenvolvimento.md) executa os testes que verificam as restrições descritas aqui. A arquitetura C4 (US-04) define os contêineres que usam estes bancos, e a [estrutura de mensageria](estrutura-mensageria-kafka.md) (US-06) define o contrato dos eventos.
