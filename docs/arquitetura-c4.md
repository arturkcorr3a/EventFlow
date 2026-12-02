# Arquitetura no Modelo C4 — EventFlow

> Atende ao item do Pacote 2 "Descrição da arquitetura no modelo C4 descrito no enunciado" e à história US-04: visão de Contexto (Nível 1), Contêineres (Nível 2) e Componentes (Nível 3), detalhando os cinco microsserviços, a comunicação síncrona e assíncrona, o isolamento de dados e os mecanismos de resiliência para alta concorrência.

## 1. Visão geral

O **EventFlow** é uma plataforma distribuída de bilhetagem, reserva e controle de acesso para megaeventos, projetada para suportar picos severos de tráfego (*flash crowd*) no instante de abertura de vendas. Para evitar gargalos de conexões de banco de dados e o acoplamento temporal típico de arquiteturas puramente síncronas, o sistema adota o estilo arquitetural de **microsserviços orientados a eventos (Event-Driven Microservices)**.

As operações que exigem resposta imediata de consistência forte — como o bloqueio atômico de assentos — são isoladas em transações curtas no serviço dono do recurso, enquanto o processamento subsequente — confirmação de pagamento, emissão de ingressos em PDF com QR Code, envio de comprovantes, atualização de tela em tempo real e agregação de métricas — ocorre de forma assíncrona via **Apache Kafka**, protegido pelos padrões **Transactional Outbox** e **Idempotent Consumer**.

No ciclo SDD descrito em [`processo-desenvolvimento-ia.md`](processo-desenvolvimento-ia.md), esta arquitetura define as fronteiras de contêineres e componentes que guiam as especificações em `openspec/specs/<modulo>/spec.md`, o modelo de dados em `docs/modelo-dados-conceitual.md` e a automação de CI/CD em `docs/pipeline-desenvolvimento.md`.

| Item | Escolha arquitetural |
|---|---|
| Estilo arquitetural | Microsserviços orientados a eventos (REST + Kafka + WebSocket) |
| Front-end | Single Page Application (SPA) em React com TypeScript (Vite), em `frontend/` |
| Borda e roteamento | API Gateway com Spring Cloud Gateway em `services/gateway/` (ponto único de entrada para a SPA) |
| Back-end | Java com Spring Boot, um projeto independente por microsserviço em `services/<nome>/` |
| Identidade e acesso | Keycloak (OIDC / OAuth 2.0, tokens JWT stateless e RBAC) |
| Persistência relacional | PostgreSQL, com isolamento de um banco por microsserviço (*Database per Service*) |
| Cache, sessão e locks | Redis, particionado logicamente por prefixo de serviço |
| Streaming de eventos | Apache Kafka + UI de administração de mensageria |
| Tempo real na interface | WebSocket para notificação imediata de status de compra e emissão |
| Consistência e resiliência | *Transactional Outbox*, `Idempotency-Key` HTTP, *Idempotent Consumer* (`EVENTO_PROCESSADO`) e *Dead Letter Topics* (DLT) |
| Orquestração local e CI | Docker Compose e GitHub Actions com Testcontainers |

| Módulo do enunciado | Serviço (`services/`) | Banco (`PostgreSQL`) | Papel arquitetural |
|---|---|---|---|
| Identidade e Governança | `iam` | `iam_db` | Autenticação integrada ao Keycloak, sessão com refresh token no Redis, autorização RBAC, gestão de organizadores e auditoria de credenciais |
| Inventário e Concorrência | `inventario` | `inventario_db` | Catálogo de eventos de alta leitura (com cache Redis), mapas de assentos, lotes, alocação atômica (zero *overselling*) e expiração estrita de reservas em 10 minutos |
| Transações e Checkout | `checkout` | `checkout_db` | Máquina de estados finitos do pedido, controle de `Idempotency-Key`, integração com gateway de pagamento e publicação atômica via *Transactional Outbox* |
| Mensageria e Despacho | `emissao` | `emissao_db` | Consumo idempotente de pagamentos confirmados, geração de ingresso em PDF com carimbo de tempo e QR Code assinado, envio de e-mail e push via WebSocket |
| Análise e Operações | `telemetria` | `telemetria_db` | Ingestão contínua de eventos de navegação, consumo dos tópicos de domínio do Kafka e agregação em janelas para painéis em tempo real |

Este documento descreve a arquitetura planejada para o produto completo e serve de referência para a implementação incremental nas Releases R1 (Pacote 3) e R2 (Pacote 4). O estado atual da implementação está registrado na seção 9.

---

## 2. Diretrizes e princípios arquiteturais

1. **Autonomia e propriedade exclusiva de dados (*Database per Service*).** Cada microsserviço possui seu próprio banco lógico no PostgreSQL (`iam_db`, `inventario_db`, `checkout_db`, `emissao_db`, `telemetria_db`) e credenciais exclusivas. Nenhum serviço acessa tabelas de outro; o compartilhamento de informações ocorre exclusivamente por contratos de API ou eventos no Kafka.
2. **Desacoplamento temporal nos fluxos pós-reserva.** O comprador não aguarda de forma síncrona a geração do PDF, o disparo de e-mail ou a contabilização analítica. Confirmado o pagamento, o evento é publicado no Kafka e os serviços consumidores processam o trabalho pesado em segundo plano, notificando a SPA via WebSocket.
3. **Tolerância zero a sobre-venda (*Zero Overselling*).** A disputa por ingressos na abertura de vendas é resolvida de forma atômica no Serviço de Inventário por meio de escrita condicional/bloqueio otimista no PostgreSQL (`ASSENTO.estado = LIVRE` em setores numerados e decremento atômico de `LOTE.quantidade_disponivel >= 0` em setores de pista), auxiliado por locks de curta duração no Redis para aliviar contenção.
4. **Expiração determinística em 10 minutos.** Toda reserva temporária persiste o instante `expira_em = criada_em + 10 min` no banco relacional. Um *worker* dedicado no Inventário varre reservas vencidas independentemente de memória local, devolve os lugares ao inventário e publica o evento de expiração na mesma transação ACID.
5. **Eliminação do *Dual-Write Dilemma* via *Transactional Outbox*.** Nenhum serviço publica diretamente no Kafka dentro de uma transação de negócio que altera o banco relacional. A mudança de estado e o registro na tabela `OUTBOX` são confirmados na mesma transação ACID do PostgreSQL, e um *worker* assíncrono (*Outbox Relay*) despacha os eventos pendentes ao Kafka.
6. **Idempotência de ponta a ponta (HTTP e Mensageria).** Na borda HTTP do Checkout, requisições de criação e pagamento de pedido exigem o cabeçalho `Idempotency-Key`, persistido na tabela `CHAVE_IDEMPOTENCIA`. No consumo do Kafka e de webhooks externos, todos os consumidores registram o identificador da mensagem na tabela `EVENTO_PROCESSADO` dentro da mesma transação ACID que aplica o efeito de domínio.
7. **Segurança transversal *stateless* (JWT + RBAC).** O Keycloak atua como provedor de identidade OIDC. Os tokens de acesso JWT assinados criptograficamente carregam o identificador do usuário (`sub`) e seus papéis (`CLIENTE`, `ORGANIZADOR`, `OPERADOR`, `ADMIN`), permitindo que o API Gateway e os microsserviços validem permissões localmente sem consultar o IAM a cada requisição.

---

## 3. Nível 1 — Diagrama de Contexto do Sistema

O Nível 1 do Modelo C4 delimita a fronteira da plataforma **EventFlow**, os quatro perfis de usuários previstos nos requisitos de negócio e os três sistemas externos com os quais a plataforma interage.

```mermaid
flowchart TB
    subgraph Usuarios["Perfis de Usuários (Atores)"]
        CLI["<b>Comprador (Cliente)</b><br/><i>[Pessoa]</i><br/>Consulta catálogo, reserva assentos,<br/>paga pedidos e acessa ingressos."]
        ORG["<b>Organizador</b><br/><i>[Pessoa]</i><br/>Cadastra produtora, publica eventos,<br/>configura setores/lotes e acompanha vendas."]
        OPE["<b>Operador</b><br/><i>[Pessoa]</i><br/>Valida QR Codes na entrada do evento<br/>e monitora o painel operacional."]
        ADM["<b>Administrador (Admin)</b><br/><i>[Pessoa]</i><br/>Gerencia usuários e papéis RBAC,<br/>aprova organizadores e audita credenciais."]
    end

    subgraph Fronteira["Fronteira de Software"]
        EF["<b>Plataforma EventFlow</b><br/><i>[Sistema de Software]</i><br/>Plataforma distribuída de bilhetagem, reserva temporária<br/>de assentos (10 min), checkout resiliente, emissão de<br/>ingressos em PDF/QR Code e telemetria em tempo real."]
    end

    subgraph Externos["Sistemas Externos"]
        KC["<b>Provedor de Identidade (Keycloak)</b><br/><i>[Sistema Externo]</i><br/>Autenticação OIDC/OAuth 2.0, emissão e<br/>assinatura criptográfica de tokens JWT e papéis RBAC."]
        GW["<b>Gateway Bancário / Financeiro</b><br/><i>[Sistema Externo / Simulador]</i><br/>Processa cobranças de pedidos e notifica<br/>aprovação ou recusa via webhook HTTP."]
        SMTP["<b>Serviço de Disparo de E-mails</b><br/><i>[Sistema Externo / Servidor SMTP]</i><br/>Realiza a entrega de comprovantes de compra<br/>e ingressos em PDF na caixa postal do comprador."]
    end

    CLI -->|"Navega no catálogo, reserva assentos,<br/>envia pagamento e recebe status ao vivo<br/>[HTTPS / WebSocket]"| EF
    ORG -->|"Cria eventos, mapas de assentos e lotes;<br/>consulta métricas de vendas e ocupação<br/>[HTTPS]"| EF
    OPE -->|"Valida ingressos via leitura de QR Code<br/>e acompanha saúde operacional<br/>[HTTPS]"| EF
    ADM -->|"Aprova organizadores, administra papéis<br/>e consulta trilhas de auditoria<br/>[HTTPS]"| EF

    EF -->|"Autentica credenciais, sincroniza papéis RBAC<br/>e obtém chaves públicas (JWKS)<br/>[HTTPS / OIDC]"| KC
    EF -->|"Submete solicitações de cobrança<br/>[HTTPS / REST]"| GW
    GW -->|"Notifica resultado assíncrono do pagamento<br/>(aprovado / recusado)<br/>[HTTPS / Webhook]"| EF
    EF -->|"Envia comprovantes e ingressos anexados<br/>[SMTP]"| SMTP
    SMTP -.->|"Entrega e-mail com comprovante e PDF"| CLI
```

### 3.1 Perfis de usuários

| Perfil | Papel no domínio | Principais interações com o EventFlow | Histórias relacionadas |
|---|---|---|---|
| **Comprador (Cliente)** | Usuário final que adquire ingressos | Cria conta e autentica-se; navega no catálogo de eventos de alta leitura; visualiza mapa de assentos com disponibilidade ao vivo; aloca reserva temporária (10 min) ou cancela reserva; realiza checkout e pagamento; recebe atualização instantânea na tela via WebSocket e baixa o ingresso em PDF com QR Code | US-12, US-13, US-21 a US-25, US-27 a US-30, US-34 a US-37 |
| **Organizador** | Produtora ou responsável por eventos | Solicita credenciamento da produtora (CNPJ); cria e publica eventos; define mapas de assentos (numerados ou pista) e lotes sequenciais de venda; acompanha painel analítico de vendas, receita, conversão e ocupação por setor em tempo real | US-15, US-18 a US-20, US-43 |
| **Operador** | Equipe de operação e portaria | Realiza a leitura e validação do token assinado do QR Code dos ingressos no controle de acesso do evento; monitora o painel operacional da plataforma (latência, erros, *consumer lag*, fila do Outbox e DLQ) | US-14, US-44 (e validação de entrada) |
| **Administrador (Admin)** | Governança e segurança da plataforma | Aprova ou suspende cadastros de organizadores; gerencia contas de usuários e atribuição de papéis RBAC (`CLIENTE`, `ORGANIZADOR`, `OPERADOR`, `ADMIN`); consulta os registros imutáveis de auditoria de credenciais | US-14, US-15, US-16, US-17 |

### 3.2 Sistemas externos

| Sistema externo | Natureza no projeto | Protocolo de integração | Responsabilidade e fronteira |
|---|---|---|---|
| **Provedor de Identidade (Keycloak)** | Contêiner de infraestrutura dedicado no `docker-compose.yml` | REST / OIDC / OAuth 2.0 (JWKS) | Armazena credenciais (hashes de senha) e papéis RBAC; emite tokens JWT assinados criptograficamente. O EventFlow nunca armazena senhas em `iam_db` |
| **Gateway Bancário / Financeiro** | Simulador de gateway de pagamento (US-29): serviço `services/simulador-pagamento/` no Docker Compose, porta 8086, sem banco e sem rota no API Gateway | HTTP REST (envio) e Webhook HTTP (retorno) | Recebe requisições de cobrança e de estorno do Checkout, simula latência/aprovação/recusa/erro de transações financeiras e dispara callbacks de confirmação, assinados com HMAC-SHA256, com identificador único de transação (`gateway_transacao_id`) para a rota interna do Checkout (US-30). Contrato na seção 3.3 |
| **Serviço de Disparo de E-mails** | Servidor SMTP simulado em ambiente de desenvolvimento: Mailpit no Docker Compose, com interface web na porta 8025 | SMTP | Recebe do serviço de Emissão as mensagens transacionais contendo o comprovante da compra e o ingresso gerado em PDF para entrega ao comprador |

### 3.3 Contrato do Gateway Bancário simulado (US-29)

Resumo do contrato que o **Adaptador do Gateway de Pagamento** e o **Controlador de Webhook de Pagamento** do Checkout (US-30) consomem. A referência completa, com exemplos, está no [README do simulador](../services/simulador-pagamento/README.md), e os requisitos, na spec [`simulador-pagamento`](../openspec/specs/simulador-pagamento/spec.md).

| Interação | Contrato |
|---|---|
| Criar cobrança | `POST http://simulador-pagamento:8086/api/simulador-pagamento/cobrancas`, cabeçalho `Idempotency-Key` obrigatório, corpo `{referencia, valor, numeroCartao, urlRetorno}`. Resposta `202` com `transacaoId` (o `PAGAMENTO.gateway_transacao_id`) e `estado` `PENDENTE` |
| Resultado | Pelo cartão de teste (`4111111111111111` aprova; `4000000000000002` recusa com `CARTAO_RECUSADO`; `4000000000009995` recusa com `SALDO_INSUFICIENTE`; `4000000000000036` atrasa a resposta e aprova; `4000000000000119` responde `500` sem criar cobrança) ou por um modo configurado que vale para qualquer cartão (`PUT /api/simulador-pagamento/configuracao` com `modo` `APROVADO`, `RECUSADO`, `ATRASO` ou `ERRO`, e `atrasoRespostaMs` para testar timeout e circuit breaker) |
| Webhook | `POST` na `urlRetorno` informada na cobrança, com `{webhookId, transacaoId, referencia, estado, motivo, valor, ocorridoEm}` e os cabeçalhos `X-Webhook-Id` e `X-Webhook-Tentativa`. `estado` é `APROVADO` ou `RECUSADO`; a falha é a resposta `500` ou o timeout da criação, e o `PAGAMENTO` em `FALHA` é decidido pelo Checkout |
| Repetição | O `webhookId` e o corpo são iguais em todas as entregas, e o `webhookId` é o identificador gravado em `EVENTO_PROCESSADO`. O simulador repete enquanto o destino não responde `2xx` (até 5 entregas, a cada 2 s, por padrão) e reenvia sob demanda em `POST .../cobrancas/{transacaoId}/webhook/reenvios` |
| Idempotência | Mesma chave e mesmo corpo devolvem a resposta original com `Idempotent-Replayed: true`, sem nova cobrança nem novo webhook; corpo diferente dá `422`; chave ainda em processamento dá `409`; o erro simulado não fica gravado na chave |
| Assinatura (US-30) | Toda entrega do webhook leva `X-Webhook-Assinatura: sha256=<hex>`, o HMAC-SHA256 dos bytes do corpo com o segredo compartilhado `PAGAMENTO_WEBHOOK_SECRET` (obrigatório no simulador e no Checkout). O Checkout responde `401` a assinatura ausente ou diferente |
| Estorno (US-30) | `POST .../cobrancas/{transacaoId}/estornos` com `Idempotency-Key` (mesma semântica da criação): cobrança `APROVADO` vai a `ESTORNADO`, resposta `200` síncrona, sem webhook; outro estado dá `409` `COBRANCA_NAO_ESTORNAVEL` |

As divergências que a US-29 deixou para a US-30 (design D10 da US-29) foram resolvidas no [`design.md` da US-30](../openspec/changes/archive/2026-12-02-us-30-pagar-pedido/design.md):

- **Caminho do webhook (D4).** O simulador chama o Checkout direto pela rede interna, em `POST http://checkout:8083/internal/webhooks/pagamentos` (`urlRetorno`, variável `PAGAMENTO_WEBHOOK_URL`). A rota fica fora de `/api/**`, e o API Gateway, que só roteia `/api/**` e `/ws/**`, não a expõe. Os diagramas das seções 4, 5.3 e 6.2 foram atualizados.
- **Autenticação do webhook (D5).** Sem JWT: a rota é aberta no `SecurityConfig` e autenticada pela assinatura HMAC-SHA256 do corpo. A spec [`autorizacao-rbac`](../openspec/specs/autorizacao-rbac/spec.md) lista a rota entre as que aceitam chamada sem token.
- **Estorno (D3).** O simulador ganhou a rota de estorno, e o Checkout a usa para a compensação da decisão 5 da seção 8.
- **`FALHA` (D8).** O Checkout grava `PAGAMENTO` em `FALHA` quando o gateway responde erro ou não pode ser contatado, e devolve o pedido a `RESERVADO` com o motivo `PAGAMENTO_FALHOU`.

---

## 4. Nível 2 — Diagrama de Contêineres

O Nível 2 do Modelo C4 detalha a distribuição física e lógica da plataforma em unidades executáveis independentes (contêineres), orquestradas via `docker-compose.yml` (US-09 e US-11). A arquitetura separa a aplicação web (SPA), o API Gateway de borda, os cinco microsserviços Spring Boot, os cinco bancos PostgreSQL isolados, o Redis, o cluster Apache Kafka (com sua interface gráfica) e o armazenamento de arquivos PDF.

```mermaid
flowchart TB
    subgraph Atores["Usuários"]
        USR["<b>Cliente / Organizador /<br/>Operador / Admin</b><br/><i>[Navegador Web]</i>"]
    end

    subgraph FrontendLayer["Camada de Apresentação e Borda"]
        SPA["<b>Single Page Application (SPA)</b><br/><i>[Contêiner: React / TypeScript]</i><br/>Interface para catálogo, mapa de assentos,<br/>checkout, ingressos e painéis em tempo real."]
        APIGW["<b>API Gateway</b><br/><i>[Contêiner: Spring Cloud Gateway]</i><br/>Ponto único de entrada HTTP e WebSocket;<br/>roteamento e validação transversal de JWT."]
    end

    subgraph Microservices["Microsserviços de Domínio (Java / Spring Boot)"]
        IAM["<b>Serviço de IAM</b><br/><i>[Contêiner: Spring Boot]</i><br/>Perfil do usuário, sessão, gestão de organizadores,<br/>usuários, RBAC e auditoria de credenciais."]
        INV["<b>Serviço de Inventário</b><br/><i>[Contêiner: Spring Boot]</i><br/>Catálogo de eventos, mapas de assentos,<br/>lotes, reserva atômica e expiração em 10 min."]
        CHK["<b>Serviço de Checkout</b><br/><i>[Contêiner: Spring Boot]</i><br/>Máquina de estados do pedido, Idempotency-Key,<br/>integração de pagamento e Transactional Outbox."]
        EMI["<b>Serviço de Emissão e Notificações</b><br/><i>[Contêiner: Spring Boot + WebSocket]</i><br/>Geração de PDF/QR Code assinado, envio de<br/>e-mails, validação de acesso e push WebSocket."]
        TEL["<b>Serviço de Telemetria</b><br/><i>[Contêiner: Spring Boot]</i><br/>Coleta de eventos de navegação, agregação<br/>contínua em janelas e API de métricas."]
    end

    subgraph DataLayer["Camada de Persistência, Cache e Streaming"]
        PG_IAM[("<b>iam_db</b><br/><i>[PostgreSQL]</i><br/>Usuários, organizadores<br/>e auditoria.")]
        PG_INV[("<b>inventario_db</b><br/><i>[PostgreSQL]</i><br/>Eventos, setores, assentos,<br/>lotes, reservas e outbox.")]
        PG_CHK[("<b>checkout_db</b><br/><i>[PostgreSQL]</i><br/>Pedidos, histórico, pagamentos,<br/>idempotência e outbox.")]
        PG_EMI[("<b>emissao_db</b><br/><i>[PostgreSQL]</i><br/>Ingressos, notificações,<br/>validações e outbox.")]
        PG_TEL[("<b>telemetria_db</b><br/><i>[PostgreSQL]</i><br/>Navegação bruta e<br/>métricas por janela.")]
        REDIS[("<b>Redis</b><br/><i>[Chave-Valor em Memória]</i><br/>Refresh tokens (iam:*), cache do<br/>catálogo e locks (inventario:*).")]
        KAFKA[["<b>Cluster Apache Kafka</b><br/><i>[Streaming de Eventos + Kafka UI]</i><br/>Tópicos de reservas, pedidos/pagamentos,<br/>ingressos, eventos publicados e navegação."]]
        PDFSTORE[("<b>Storage de Ingressos PDF</b><br/><i>[Volume Docker / Object Storage]</i><br/>Arquivos PDF gerados<br/>(referenciados por pdf_ref).")]
    end

    subgraph ExtSystems["Sistemas Externos"]
        KC["<b>Keycloak</b><br/><i>[Provedor OIDC]</i>"]
        FIN["<b>Gateway Financeiro</b><br/><i>[Simulador HTTP]</i>"]
        MAIL["<b>Servidor SMTP</b><br/><i>[Simulador E-mail]</i>"]
    end

    USR -->|"Acessa aplicação<br/>[HTTPS]"| SPA
    SPA -->|"Chamadas de API REST<br/>( c/ JWT e Idempotency-Key )<br/>[HTTPS / JSON]"| APIGW
    SPA -->|"Cadastro e login nas páginas<br/>do Keycloak<br/>[HTTPS / OIDC com PKCE]"| KC
    SPA <-->|"Atualização de pedido/ingresso<br/>e disponibilidade ao vivo<br/>[WebSocket / STOMP]"| APIGW

    APIGW -->|"Roteia /api/iam/**<br/>[HTTP]"| IAM
    APIGW -->|"Roteia /api/inventario/**<br/>[HTTP]"| INV
    APIGW -->|"Roteia /api/checkout/**<br/>[HTTP]"| CHK
    APIGW -->|"Roteia /api/emissao/** e /ws/**<br/>[HTTP / WebSocket]"| EMI
    APIGW -->|"Roteia /api/telemetria/**<br/>[HTTP]"| TEL
    APIGW -.->|"Obtém chaves públicas JWKS<br/>[HTTP]"| KC

    IAM -->|"Gerencia usuários e papéis<br/>[HTTP / Admin & OIDC API]"| KC
    IAM -->|"Lê/grava<br/>[JDBC]"| PG_IAM
    IAM -->|"Guarda refresh tokens<br/>[RESP]"| REDIS

    INV -->|"Lê/grava com escrita condicional<br/>[JDBC]"| PG_INV
    INV -->|"Cache de catálogo e locks<br/>[RESP]"| REDIS
    INV <-->|"Publica event.*, reservation.*<br/>Consome order.paid<br/>[Kafka Protocol]"| KAFKA

    CHK -->|"Consulta/valida reserva ativa<br/>[HTTP REST]"| INV
    CHK -->|"Lê/grava pedido e outbox<br/>[JDBC]"| PG_CHK
    CHK -->|"Inicia cobrança e estorno<br/>(timeout e circuit breaker)<br/>[HTTP REST]"| FIN
    FIN -->|"Webhook de pagamento assinado (HMAC)<br/>rede interna, /internal/webhooks/pagamentos<br/>[HTTP POST]"| CHK
    CHK <-->|"Publica order.* (order.paid)<br/>Consome reservation.*<br/>[Kafka Protocol]"| KAFKA

    EMI <-->|"Consome order.*, reservation.*<br/>e ticket.issued<br/>Publica ticket.issued<br/>[Kafka Protocol]"| KAFKA
    EMI -->|"Lê/grava<br/>[JDBC]"| PG_EMI
    EMI -->|"Persiste e lê arquivos PDF<br/>[I/O Volume]"| PDFSTORE
    EMI -->|"Envia comprovante e PDF<br/>[SMTP]"| MAIL

    TEL <-->|"Publica e consome navegação;<br/>Consome tópicos de domínio<br/>[Kafka Protocol]"| KAFKA
    TEL -->|"Lê/grava agregados<br/>[JDBC]"| PG_TEL
```

### 4.1 Descrição dos contêineres

| Contêiner | Tecnologia | Diretório / Imagem | Responsabilidades principais |
|---|---|---|---|
| **Single Page Application (SPA)** | React com TypeScript (Vite), servida via Nginx em produção/Compose | `frontend/` | Renderiza a vitrine de eventos, o mapa interativo de assentos, o fluxo de checkout com geração de `Idempotency-Key`, a carteira de ingressos com download de PDF e os painéis em tempo real (Organizador e Operador). Mantém conexão WebSocket para receber atualizações instantâneas sem *polling* |
| **API Gateway** | Spring Cloud Gateway (variante reativa, que faz proxy de WebSocket) | `services/gateway/` | Ponto único de entrada da SPA; faz roteamento por prefixo de rota (`/api/iam`, `/api/inventario`, `/api/checkout`, `/api/emissao`, `/api/telemetria`) sem reescrever o caminho, encaminha conexões WebSocket (`/ws/**`), aplica a política de CORS e valida assinaturas JWT na borda |
| **Serviço de IAM** | Java 21 + Spring Boot | `services/iam/` | Mantém o perfil local do usuário (`USUARIO`) a partir do JWT, emite e revoga *refresh tokens* armazenados no Redis (`iam:refresh:<hash>`, US-13), mantém o cadastro e aprovação de organizadores (`ORGANIZADOR`) e grava registros imutáveis em `AUDITORIA_CREDENCIAL` |
| **Serviço de Inventário** | Java 21 + Spring Boot | `services/inventario/` | Gerencia eventos, setores (numerados e pista), filas, assentos e lotes. Serve o catálogo com cache em Redis (`inventario:catalogo:*`), executa a alocação atômica de reservas com validade de 10 minutos, roda o *worker* de expiração e confirma a venda definitiva (`VENDIDO`) ao consumir `order.paid` |
| **Serviço de Checkout** | Java 21 + Spring Boot | `services/checkout/` | Controla a máquina de estados finitos do pedido (`CRIADO`, `RESERVADO`, `AGUARDANDO`, `PAGO`, `EXPIRADO`), valida `Idempotency-Key` via `CHAVE_IDEMPOTENCIA`, integra o simulador de gateway financeiro (cobrança com timeout e circuit breaker, webhook assinado recebido pela rede interna e estorno da aprovação tardia, US-30) e publica eventos de pedido/pagamento via *Transactional Outbox* |
| **Serviço de Emissão e Notificações** | Java 21 + Spring Boot + Spring WebSocket | `services/emissao/` | Consome de forma idempotente os eventos de pagamento confirmado (`order.paid`), gera o ingresso com carimbo de tempo e `qr_token` assinado, renderiza o arquivo PDF no volume de armazenamento, envia o comprovante por SMTP, valida leituras de QR Code na portaria e empurra notificações em tempo real para a SPA via **Servidor WebSocket** embutido |
| **Serviço de Telemetria** | Java 21 + Spring Boot | `services/telemetria/` | Recebe eventos de navegação da SPA (`VISUALIZACAO_EVENTO`, `SELECAO_ASSENTO`, `INICIO_CHECKOUT`) publicando-os diretamente no Kafka, consome todos os tópicos de domínio e de navegação de forma idempotente, agrega métricas em janelas de 1 minuto (`METRICA_JANELA`, `METRICA_SETOR_JANELA`) e expõe APIs analíticas e operacionais |
| **Bancos Relacionais (`*_db`)** | PostgreSQL | `infra/` (`docker-compose.yml`) | Cinco bancos de dados lógicos isolados (`iam_db`, `inventario_db`, `checkout_db`, `emissao_db`, `telemetria_db`), cada um com usuário e credenciais restritos ao seu serviço dono, conforme [`modelo-dados-conceitual.md`](modelo-dados-conceitual.md) |
| **Armazenamento Chave-Valor** | Redis | `infra/` (`docker-compose.yml`) | Guarda *refresh tokens* com TTL automático (`iam:refresh:*`), cache de alta leitura de eventos e disponibilidade (`inventario:catalogo:*`) e *locks* distribuídos de curta duração durante picos de reserva |
| **Cluster Kafka + UI de Mensageria** | Apache Kafka (KRaft) + Kafka UI (kafbat/kafka-ui, continuação mantida da Provectus Kafka-UI) | `infra/kafka/` (`docker-compose.yml`) | Barramento de streaming em tempo real para comunicação assíncrona entre serviços, com retenção configurada, particionamento por agregado e tópicos de falha (*Dead Letter Topics* — DLT). A UI permite inspecionar tópicos, partições, mensagens e *consumer lag* |
| **Storage de Ingressos PDF** | Volume Docker nomeado (`ingressos-pdf`), montado em `/data/ingressos` no contêiner da Emissão | `docker-compose.yml` | Armazena os arquivos PDF imutáveis gerados na emissão, referenciados pelo atributo `INGRESSO.pdf_ref`, evitando que o PDF precise ser regerado a cada download |

### 4.2 Comunicação síncrona vs. assíncrona entre contêineres

A arquitetura combina chamadas síncronas (onde o usuário precisa de confirmação imediata de bloqueio ou leitura) e eventos assíncronos no Kafka (onde o acoplamento temporal degradaria a disponibilidade sob pico):

| Origem | Destino | Tipo e Protocolo | Finalidade e justificativa arquitetural |
|---|---|---|---|
| SPA | Keycloak | Síncrono (`HTTPS / OIDC`) | Cadastro e login nas páginas do Keycloak, pelo fluxo de código de autorização com PKCE (S256) do cliente público `eventflow-spa`. A senha não passa pela SPA nem pelos serviços (US-12) |
| SPA | API Gateway → Microsserviços | Síncrono (`HTTPS / REST`) | Operações iniciadas pelo usuário (consulta ao catálogo, reserva de assento, criação/pagamento de pedido, download de PDF e leitura de painéis) |
| Checkout | Inventário | Síncrono (`HTTP / REST`) ou validação de estado da Reserva | Ao criar o pedido a partir de um `reserva_id`, o Checkout valida/obtém os dados da reserva ativa (assentos, lote, valor e `expira_em`) para copiá-los ao `PEDIDO` (seção 8.1) |
| Checkout | Gateway Financeiro (simulador) → Checkout | Síncrono (`HTTP / REST`, timeout e circuit breaker) e retorno assíncrono (webhook HTTP assinado, rede interna) | O pagamento só espera a aceitação da cobrança, no máximo 3 s; o resultado (aprovado ou recusado) chega pelo webhook em `/internal/webhooks/pagamentos`, que não passa pelo API Gateway. A aprovação tardia é estornada pelo mesmo canal síncrono (US-30) |
| Inventário | Kafka → Checkout, Emissão, Telemetria | Assíncrono (`Kafka`) | Publicação via Outbox de eventos de ciclo de vida do evento e da reserva (`event.published` no tópico `inventario.eventos`; `reservation.created`, `reservation.expired` e `reservation.cancelled` no tópico `inventario.reservas`) |
| Checkout | Kafka → Inventário, Emissão, Telemetria | Assíncrono (`Kafka`) | Publicação via Outbox das transições do pedido e do pagamento no tópico `checkout.pedidos` (`order.status-changed`, inclusive a recusa de pagamento, e `order.paid`), disparando a emissão de ingressos e a confirmação definitiva dos assentos sem bloquear a thread HTTP do pagamento |
| Emissão | Kafka → Telemetria e a própria Emissão | Assíncrono (`Kafka`) | Publicação via Outbox de `ticket.issued` no tópico `emissao.ingressos` após geração do PDF e do QR Code |
| Emissão | SPA (via API Gateway) | Assíncrono bidirecional (`WebSocket`) | Push em tempo real para o navegador do comprador assim que o pagamento é processado e o ingresso emitido (US-37) |
| SPA | Telemetria → Kafka | Assíncrono (`HTTP 202` → `Kafka`) | Coleta não-bloqueante de cliques e navegação do usuário (US-41), escrita diretamente no tópico `telemetria.navegacao` sem passar por banco relacional antes do broker |

---

## 5. Nível 3 — Diagrama de Componentes

O Nível 3 do Modelo C4 decompõe cada microsserviço em seus componentes internos. Todos os cinco serviços seguem uma **organização interna padronizada** que isola o núcleo de domínio (regras de negócio e máquinas de estado, alvo da meta de cobertura de testes unitários ≥ 70% no JaCoCo definida em [`pipeline-desenvolvimento.md`](pipeline-desenvolvimento.md)) dos adaptadores de borda (HTTP, WebSocket, Kafka, Banco e Sistemas Externos):

- **Controladores de Borda e Filtros (`api / web`):** recebem requisições HTTP/WebSocket, validam o token JWT/RBAC e aplicam interceptadores transversais (como o filtro de `Idempotency-Key` no Checkout).
- **Casos de Uso e Serviços de Domínio (`application / domain`):** orquestram as regras de negócio, invariantes e máquinas de estados finitos (`RESERVA`, `PEDIDO`, `PAGAMENTO`, `INGRESSO`).
- **Repositórios (`persistence`):** encapsulam o acesso ACID ao PostgreSQL e comandos ao Redis.
- **Workers de Background (`workers`):** executam tarefas periódicas desacopladas da requisição HTTP, como o **Worker do Transactional Outbox** (presente em Inventário, Checkout e Emissão) e o **Worker de Expiração de Reservas** (no Inventário).
- **Consumidores de Mensageria (`messaging`):** listeners Kafka que verificam e gravam na tabela `EVENTO_PROCESSADO` antes de invocar o caso de uso correspondente, encaminhando falhas exauridas para o *Dead Letter Topic* (DLT).

---

### 5.1 Componentes — Serviço de IAM (`services/iam`)

```mermaid
flowchart TB
    APIGW["<b>API Gateway</b>"]
    KC["<b>Keycloak</b><br/><i>[Sistema Externo]</i>"]
    PG_IAM[("<b>iam_db</b><br/><i>[PostgreSQL]</i>")]
    REDIS[("<b>Redis</b><br/><i>[iam:refresh:*]</i>")]

    subgraph IAM_Svc["Serviço de IAM (Spring Boot)"]
        SEC_IAM["<b>Filtro de Segurança JWT & RBAC</b><br/><i>[Spring Security Resource Server]</i><br/>Valida assinatura JWT (JWKS) e extrai<br/>claims (sub, roles) e IP de origem."]
        AUTH_CTRL["<b>Controlador de Autenticação</b><br/><i>[REST Controller]</i><br/>Perfil do usuário autenticado (/me),<br/>início, renovação e encerramento da sessão."]
        ORG_CTRL["<b>Controlador de Organizadores e Usuários</b><br/><i>[REST Controller]</i><br/>Cadastro/aprovação de organizadores,<br/>gestão de papéis e consulta de auditoria."]

        AUTH_UC["<b>Serviço de Autenticação e Sessão</b><br/><i>[Caso de Uso]</i><br/>Sincroniza USUARIO a partir do JWT, rotação<br/>de refresh token e revogação no logout."]
        ORG_UC["<b>Serviço de Governança e Organizadores</b><br/><i>[Caso de Uso]</i><br/>Valida CNPJ único, aprova/suspende produtora<br/>e sincroniza papel ORGANIZADOR no Keycloak."]
        AUD_UC["<b>Serviço de Auditoria de Credenciais</b><br/><i>[Caso de Uso + Worker]</i><br/>Importa do Keycloak, a cada 30 s, os eventos de login,<br/>falha, logout, troca de senha, papel e bloqueio."]

        KC_CLI["<b>Adaptador Keycloak</b><br/><i>[HTTP Client]</i><br/>Consome a API OIDC de token e a Admin REST API<br/>para atribuição de papéis e bloqueio."]
        USR_REPO["<b>Repositório de Usuários e Organizadores</b><br/><i>[JDBC]</i><br/>Persiste USUARIO e ORGANIZADOR."]
        AUD_REPO["<b>Repositório Append-Only de Auditoria</b><br/><i>[JDBC / JPA Repository]</i><br/>Executa exclusivamente INSERT e SELECT<br/>filtrados em AUDITORIA_CREDENCIAL."]
        REF_REPO["<b>Repositório de Refresh Tokens</b><br/><i>[Spring Data Redis]</i><br/>Guarda o refresh token sob o hash do<br/>cookie de sessão, com TTL da sessão."]
    end

    APIGW -->|"HTTPS / REST"| SEC_IAM
    SEC_IAM --> AUTH_CTRL
    SEC_IAM --> ORG_CTRL

    AUTH_CTRL --> AUTH_UC
    ORG_CTRL --> ORG_UC
    ORG_CTRL --> AUD_UC

    AUTH_UC --> KC_CLI
    AUTH_UC --> USR_REPO
    AUTH_UC --> REF_REPO

    ORG_UC --> KC_CLI
    ORG_UC --> USR_REPO

    AUD_UC --> KC_CLI
    AUD_UC --> AUD_REPO

    KC_CLI -->|"HTTPS"| KC
    USR_REPO -->|"JDBC"| PG_IAM
    AUD_REPO -->|"JDBC"| PG_IAM
    REF_REPO -->|"RESP"| REDIS
```

| Componente | Responsabilidade interna | Histórias |
|---|---|---|
| **Filtro de Segurança JWT & RBAC** | Valida tokens JWT emitidos pelo Keycloak e aplica controle de acesso granular por papel (`CLIENTE`, `ORGANIZADOR`, `OPERADOR`, `ADMIN`) nas rotas administrativas e de perfil | US-13, US-14 |
| **Controlador de Autenticação** | Expõe o perfil do usuário autenticado (`GET /api/iam/me`) e as rotas de sessão da US-13, autenticadas por um cookie `HttpOnly` e não pelo bearer: `POST /api/iam/sessao` (recebe o código de autorização e o `code_verifier` do login), `POST /api/iam/sessao/renovacao` e `DELETE /api/iam/sessao`. Cadastro e login acontecem nas páginas do Keycloak, abertas pela SPA com OIDC e PKCE; o IAM só troca o código | US-12, US-13 |
| **Controlador de Organizadores e Usuários** | Expõe rotas para solicitação de cadastro de produtora, aprovação/suspensão por Admin, gestão de papéis de usuários e consulta filtrada da trilha de auditoria. Na US-15, a produtora solicita e consulta o credenciamento em `/api/iam/organizadores` e `/api/iam/organizadores/me`, e o Admin lista, aprova e suspende em `/api/iam/admin/organizadores` (exige `ADMIN`). O papel `ORGANIZADOR` é alterado pela Admin API do Keycloak antes de o estado ser gravado. Na US-16, o Admin busca as contas do Keycloak, dá e tira `OPERADOR` e `ADMIN` e bloqueia ou desbloqueia contas em `/api/iam/admin/usuarios` (exige `ADMIN`) | US-15, US-16, US-17 |
| **Serviço de Autenticação e Sessão** | Cria ou atualiza o `USUARIO` a partir das claims do JWT no primeiro acesso de cada pessoa (US-12); na US-13, troca o código de autorização pelos tokens no Keycloak, grava o refresh token no Redis sob o hash de um token de sessão opaco (entregue à SPA em cookie), troca esse token a cada renovação e remove a sessão no logout, encerrando-a também no Keycloak. No bloqueio de conta (US-16), as sessões são encerradas no Keycloak, e a renovação seguinte responde `401` e remove a chave do Redis; as chaves não são apagadas na hora porque não há índice por usuário (o que estava previsto aqui; design D4 da US-16) | US-12, US-13, US-16 |
| **Serviço de Governança e Organizadores** | Garante a unicidade de CNPJ, aplica a transição de estado do `ORGANIZADOR` (`PENDENTE` → `APROVADO` / `SUSPENSO`) e sincroniza o papel correspondente no Keycloak. Na US-16, também atribui e remove `OPERADOR` e `ADMIN` (nunca o próprio `ADMIN` de quem chama) e bloqueia contas: desabilita a conta e encerra as sessões no Keycloak antes de gravar `USUARIO.estado` | US-15, US-16 |
| **Serviço de Auditoria de Credenciais** | Um worker lê periodicamente os eventos de usuário e administrativos do próprio Keycloak (Admin API, service account `eventflow-iam`) e grava cada evento sensível (`LOGIN`, `FALHA_LOGIN`, `LOGOUT`, `TROCA_SENHA`, `ALTERACAO_PAPEL`, `BLOQUEIO`) em `AUDITORIA_CREDENCIAL` em modo *append-only*, com cursor por fonte e sem duplicar eventos. Assim cobre o que acontece nas páginas do Keycloak e as ações administrativas de qualquer história, sem que os outros casos de uso gravem auditoria | US-17 |
| **Adaptador Keycloak** | Isola as chamadas HTTP para o servidor Keycloak (troca e renovação de tokens da sessão e administração de usuários/roles). As chamadas à Admin API compartilham o token da service account `eventflow-iam` (US-16) | US-13 a US-17 |
| **Repositórios (`USR_REPO`, `AUD_REPO`, `REF_REPO`)** | Persistência relacional em `iam_db` e gerenciamento de chaves `iam:refresh:<hash>` no Redis | US-12 a US-17 |

---

### 5.2 Componentes — Serviço de Inventário (`services/inventario`)

```mermaid
flowchart TB
    APIGW["<b>API Gateway</b>"]
    CHK_SVC["<b>Serviço de Checkout</b>"]
    PG_INV[("<b>inventario_db</b><br/><i>[PostgreSQL]</i>")]
    REDIS[("<b>Redis</b><br/><i>[inventario:*]</i>")]
    KAFKA[["<b>Cluster Kafka</b>"]]

    subgraph INV_Svc["Serviço de Inventário (Spring Boot)"]
        SEC_INV["<b>Filtro de Segurança JWT & RBAC</b><br/><i>[Spring Security]</i><br/>Garante papel ORGANIZADOR na gestão de<br/>eventos e CLIENTE nas reservas."]
        CAT_CTRL["<b>Controlador de Catálogo e Eventos</b><br/><i>[REST Controller]</i><br/>CRUD de eventos, setores, filas e lotes;<br/>consulta pública de alta leitura e mapa ao vivo."]
        RES_CTRL["<b>Controlador deBorda de Reservas</b><br/><i>[REST Controller]</i><br/>Alocação de reserva temporária, consulta<br/>de reserva ativa e cancelamento pelo cliente."]

        CAT_UC["<b>Caso de Uso de Catálogo e Eventos</b><br/><i>[Serviço de Domínio]</i><br/>Valida capacidade de setores vs. soma de lotes,<br/>publica evento e gerencia leitura cacheada."]
        RES_UC["<b>Caso de Uso de Alocação e Devolução Atômica</b><br/><i>[Serviço de Domínio]</i><br/>Bloqueia assentos/lotes sem sobre-venda,<br/>define expira_em (+10 min) e devolve lugares."]

        EXP_WRK["<b>Worker de Expiração de Reservas</b><br/><i>[Scheduled Worker]</i><br/>Varre periodicamente reservas ATIVA com<br/>expira_em vencido e aciona devolução atômica."]
        OUT_WRK_INV["<b>Worker do Outbox (Inventário)</b><br/><i>[Scheduled / Polling Publisher]</i><br/>Lê linhas pendentes da tabela OUTBOX em<br/>ordem de sequência e publica no Kafka."]
        ORD_CONS["<b>Consumidor de Pagamentos Confirmados</b><br/><i>[Kafka Listener]</i><br/>Consome order.paid de forma idempotente,<br/>confirma RESERVA e marca ASSENTO = VENDIDO."]

        INV_REPO["<b>Repositório de Eventos, Assentos e Reservas</b><br/><i>[Spring Data JPA / JDBC]</i><br/>Escrita condicional (versao / estado = LIVRE)<br/>e decremento atômico de quantidade_disponivel."]
        OUT_REPO_INV["<b>Repositório de Outbox e Idempotência</b><br/><i>[JDBC Repository]</i><br/>Grava OUTBOX e EVENTO_PROCESSADO na mesma<br/>transação ACID da mudança de domínio."]
        CACHE_REPO["<b>Repositório de Cache e Locks</b><br/><i>[Spring Data Redis]</i><br/>Cache de catálogo/disponibilidade<br/>(inventario:catalogo:*) e locks distribuídos."]
    end

    APIGW -->|"HTTPS / REST"| SEC_INV
    CHK_SVC -->|"HTTP REST (consulta reserva)"| SEC_INV
    SEC_INV --> CAT_CTRL
    SEC_INV --> RES_CTRL

    CAT_CTRL --> CAT_UC
    RES_CTRL --> RES_UC

    CAT_UC --> INV_REPO
    CAT_UC --> OUT_REPO_INV
    CAT_UC --> CACHE_REPO

    RES_UC --> CACHE_REPO
    RES_UC --> INV_REPO
    RES_UC --> OUT_REPO_INV

    EXP_WRK -->|"Aciona expiração"| RES_UC
    ORD_CONS -->|"Verifica EVENTO_PROCESSADO<br/>e confirma venda"| RES_UC
    ORD_CONS --> OUT_REPO_INV

    OUT_WRK_INV --> OUT_REPO_INV
    OUT_WRK_INV -->|"Publica event.published,<br/>reservation.*"| KAFKA
    KAFKA -->|"Entrega order.paid"| ORD_CONS

    INV_REPO -->|"JDBC (ACID)"| PG_INV
    OUT_REPO_INV -->|"JDBC (ACID)"| PG_INV
    CACHE_REPO -->|"RESP"| REDIS
```

| Componente | Responsabilidade interna | Histórias |
|---|---|---|
| **Controlador de Catálogo e Eventos** | Recebe do Organizador o cadastro de eventos, mapas de assentos e lotes; atende às consultas públicas de alta leitura do catálogo e do mapa de disponibilidade por setor. Na US-18 expõe `/api/inventario/organizador/eventos` (exige `ORGANIZADOR`), o catálogo público de eventos publicados e a entrega das imagens, gravadas em um volume local (`evento-imagens`, `IMAGENS_DIR`). Na US-19 define e consulta o mapa em `/api/inventario/organizador/eventos/{id}/mapa`; na US-20 gerencia os lotes em `.../lotes`, e o lote vigente de cada setor é calculado na leitura (`LoteVigente`), sem tarefa agendada. Na US-21 serve o catálogo público (lista com busca e filtros e página do evento) a partir do Redis, com a versão do catálogo incrementada após o commit de cada mudança relevante | US-18 a US-22 |
| **Controlador de Borda de Reservas** | Recebe pedidos de reserva de lugares do Cliente, cancelamento voluntário da reserva e consultas de validação vindas do Checkout | US-23, US-25 |
| **Caso de Uso de Catálogo e Eventos** | Garante que apenas o Organizador dono edite o evento, valida que a soma dos lotes não excede `SETOR.capacidade`, gerencia a sequência de lotes vigentes e invalida/atualiza o cache no Redis | US-18 a US-22 |
| **Caso de Uso de Alocação e Devolução Atômica** | Executa a reserva em transação única: adquire lock curto no Redis (opcional para reduzir contenção), realiza escrita condicional no PostgreSQL (`ASSENTO.estado = LIVRE` → `RESERVADO` ou decremento atômico de `LOTE.quantidade_disponivel >= 0`), cria `RESERVA` com `expira_em = criada_em + 10 min`, invalida cache do setor e insere evento `reservation.created` na `OUTBOX` | US-23, US-24, US-25 |
| **Worker de Expiração de Reservas** | Processo agendado que busca no PostgreSQL reservas em estado `ATIVA` com `expira_em <= agora` (com `FOR UPDATE SKIP LOCKED`), muda o estado para `EXPIRADA`, devolve assentos/lotes atomicamente e grava `reservation.expired` na `OUTBOX` | US-24 |
| **Consumidor de Pagamentos Confirmados** | Consome `order.paid` do Kafka, registra `evento_id` em `EVENTO_PROCESSADO`, muda a `RESERVA` para `CONFIRMADA` e os assentos para `VENDIDO` | US-32 |
| **Worker do Outbox (Inventário)** | Drena os eventos pendentes da tabela `OUTBOX` (`event.published`, `reservation.created`, `reservation.expired`, `reservation.cancelled`) e publica no Kafka | US-24, US-31 |

---

### 5.3 Componentes — Serviço de Checkout (`services/checkout`)

```mermaid
flowchart TB
    APIGW["<b>API Gateway</b>"]
    INV_SVC["<b>Serviço de Inventário</b>"]
    GW_FIN["<b>Gateway Financeiro</b><br/><i>[Simulador Externo]</i>"]
    PG_CHK[("<b>checkout_db</b><br/><i>[PostgreSQL]</i>")]
    KAFKA[["<b>Cluster Kafka</b>"]]

    subgraph CHK_Svc["Serviço de Checkout (Spring Boot)"]
        SEC_CHK["<b>Filtro de Segurança JWT</b><br/><i>[Spring Security]</i><br/>Autentica o comprador (sub do JWT)."]
        IDEMP_FLT["<b>Filtro / Interceptor de Idempotência HTTP</b><br/><i>[Web Filter / Interceptor]</i><br/>Exige cabeçalho Idempotency-Key, calcula<br/>hash do corpo e controla CHAVE_IDEMPOTENCIA."]
        ORD_CTRL["<b>Controlador de Pedidos e Pagamentos</b><br/><i>[REST Controller]</i><br/>Criação de pedido, submissão de pagamento<br/>e consulta de status do pedido."]
        WH_CTRL["<b>Controlador de Webhook de Pagamento</b><br/><i>[REST Controller, /internal/webhooks]</i><br/>Confere a assinatura HMAC e recebe o callback<br/>do gateway financeiro (aprovado / recusado)."]

        ORD_SM["<b>Máquina de Estados do Pedido</b><br/><i>[Componente de Domínio Puro]</i><br/>Governa transições CRIADO -> RESERVADO -><br/>AGUARDANDO -> PAGO | EXPIRADO e grava histórico."]
        CHK_UC["<b>Caso de Uso de Checkout e Pagamento</b><br/><i>[Serviço de Domínio]</i><br/>Cria pedido vinculado à reserva, aciona<br/>cobrança no gateway e processa resultado."]

        RES_CONS["<b>Consumidor de Eventos de Reserva</b><br/><i>[Kafka Listener]</i><br/>Consome reservation.created, reservation.expired<br/>e reservation.cancelled com idempotência."]
        OUT_WRK_CHK["<b>Worker do Outbox (Checkout)</b><br/><i>[Scheduled / Polling Publisher]</i><br/>Publica eventos da tabela OUTBOX no Kafka<br/>(incluindo order.paid) com garantia at-least-once."]
        EST_WRK["<b>Worker de Estorno</b><br/><i>[Scheduled]</i><br/>Pede ao gateway o estorno das aprovações<br/>que o pedido não pôde aceitar (US-30)."]

        INV_CLI["<b>Cliente HTTP do Inventário</b><br/><i>[REST Client]</i><br/>Obtém detalhes da reserva ativa ao iniciar<br/>o pedido."]
        GW_CLI["<b>Adaptador do Gateway de Pagamento</b><br/><i>[REST Client + Circuit Breaker]</i><br/>Envia cobrança e estorno com timeout<br/>e circuit breaker (Resilience4j)."]
        ORD_REPO["<b>Repositório de Pedidos e Pagamentos</b><br/><i>[Spring Data JPA]</i><br/>Persiste PEDIDO, ITEM_PEDIDO, HISTORICO_PEDIDO<br/>e PAGAMENTO com bloqueio otimista (versao)."]
        TECH_REPO_CHK["<b>Repositório Técnico (Outbox / Idempotência)</b><br/><i>[JDBC / JPA Repository]</i><br/>Gerencia OUTBOX, EVENTO_PROCESSADO e<br/>CHAVE_IDEMPOTENCIA em transação ACID."]
    end

    APIGW -->|"HTTPS (Rotas de compra)"| SEC_CHK
    SEC_CHK --> IDEMP_FLT
    IDEMP_FLT --> ORD_CTRL
    GW_FIN -->|"HTTP interno (Webhook assinado)"| WH_CTRL

    IDEMP_FLT --> TECH_REPO_CHK
    ORD_CTRL --> CHK_UC
    WH_CTRL --> CHK_UC

    CHK_UC --> ORD_SM
    CHK_UC --> INV_CLI
    CHK_UC --> GW_CLI
    CHK_UC --> ORD_REPO
    CHK_UC --> TECH_REPO_CHK

    RES_CONS -->|"Verifica EVENTO_PROCESSADO<br/>e aplica transição"| CHK_UC
    RES_CONS --> TECH_REPO_CHK

    OUT_WRK_CHK --> TECH_REPO_CHK
    EST_WRK --> CHK_UC
    OUT_WRK_CHK -->|"Publica order.paid e<br/>eventos de pedido"| KAFKA
    KAFKA -->|"Entrega reservation.*"| RES_CONS

    INV_CLI -->|"HTTP REST"| INV_SVC
    GW_CLI -->|"HTTP REST"| GW_FIN
    ORD_REPO -->|"JDBC (ACID)"| PG_CHK
    TECH_REPO_CHK -->|"JDBC (ACID)"| PG_CHK
```

| Componente | Responsabilidade interna | Histórias |
|---|---|---|
| **Filtro / Interceptor de Idempotência HTTP** | Intercepta `POST` de criação de pedido e de pagamento; consulta `CHAVE_IDEMPOTENCIA` (`cliente_id`, `operacao`, `chave`). Se concluída com mesmo `hash_corpo`, devolve a resposta original sem reexecutar; se corpo divergente, retorna `422`; se em processamento concorrente, retorna `409`. No pagamento, a chave é concluída na transação que grava a resposta síncrona do gateway, sem esperar o webhook (design D7 da US-30) | US-28, US-30 |
| **Controlador de Pedidos e Pagamentos** | Expõe endpoints para criar pedido a partir de uma reserva, iniciar pagamento e consultar o estado atual e histórico do pedido | US-27, US-28, US-30 |
| **Controlador de Webhook de Pagamento** | Recebe em `POST /internal/webhooks/pagamentos`, pela rede interna e sem JWT, as notificações do simulador de gateway financeiro; recusa com `401` assinatura HMAC-SHA256 ausente ou inválida e garante que callbacks repetidos tenham efeito único via `EVENTO_PROCESSADO` (`webhookId`) | US-29, US-30 |
| **Máquina de Estados do Pedido** | Componente central de domínio que valida estritamente as transições permitidas (`CRIADO` → `RESERVADO` → `AGUARDANDO` → `PAGO` ou `EXPIRADO`), impedindo que um pedido `EXPIRADO` ou `PAGO` mude de estado, e gera registros em `HISTORICO_PEDIDO` (inclusive para tentativas rejeitadas, com `aceita = false`) | US-27, US-32 |
| **Caso de Uso de Checkout e Pagamento** | Coordena a criação do pedido (copiando dados de evento, setor, assento e preço para independência da Emissão), registra tentativas na entidade `PAGAMENTO` (só com o pedido `RESERVADO` e mais de 60 s antes do prazo), chama o gateway fora da transação e, na aprovação até 10 s antes do prazo, atualiza `PEDIDO` para `PAGO` e insere o evento `order.paid` na tabela `OUTBOX` na mesma transação ACID; a aprovação tardia vai a estorno | US-27, US-30, US-31 |
| **Adaptador do Gateway de Pagamento** | Cliente HTTP do simulador com connect timeout de 1 s, read timeout de 3 s e circuit breaker (abre com 50% de falhas nas últimas 10 chamadas; circuito aberto recusa o pagamento com `503` antes de qualquer transição) | US-30 |
| **Worker de Estorno** | Varre os `PAGAMENTO` em `ESTORNO_PENDENTE`, pede o estorno ao gateway com uma `Idempotency-Key` estável e grava `ESTORNADO`; uma falha fica para o ciclo seguinte (métrica `eventflow_pagamento_estorno_total`) | US-30 |
| **Consumidor de Eventos de Reserva** | Consome `reservation.created`, `reservation.expired` e `reservation.cancelled` do Kafka, registrando o consumo em `EVENTO_PROCESSADO` e transicionando o pedido para `EXPIRADO` caso a reserva vença ou seja cancelada antes do pagamento | US-32 |
| **Worker do Outbox (Checkout)** | Varre registros com `publicado_em IS NULL` na tabela `OUTBOX` de `checkout_db`, publica no Kafka usando `pedido_id` como chave de partição e marca `publicado_em` | US-31 |

---

### 5.4 Componentes — Serviço de Emissão e Notificações (`services/emissao`)

```mermaid
flowchart TB
    APIGW["<b>API Gateway</b>"]
    PG_EMI[("<b>emissao_db</b><br/><i>[PostgreSQL]</i>")]
    PDFSTORE[("<b>Storage de PDFs</b><br/><i>[Volume Docker]</i>")]
    MAIL["<b>Servidor SMTP</b><br/><i>[Simulador Externo]</i>"]
    KAFKA[["<b>Cluster Kafka</b>"]]

    subgraph EMI_Svc["Serviço de Emissão e Notificações (Spring Boot)"]
        SEC_EMI["<b>Filtro de Segurança JWT & RBAC</b><br/><i>[Spring Security]</i><br/>Valida acesso do comprador ao seu PDF e<br/>papel OPERADOR na validação de portaria."]
        TKT_CTRL["<b>Controlador de Ingressos e Portaria</b><br/><i>[REST Controller]</i><br/>Consulta/download de ingressos emitidos<br/>e endpoint de validação de QR Code."]
        WS_GW["<b>Servidor / Handler WebSocket</b><br/><i>[Spring WebSocket / STOMP]</i><br/>Mantém canais autenticados com a SPA e<br/>envia push em tempo real do status/ingresso."]

        PAID_CONS["<b>Consumidor de Pagamentos Confirmados</b><br/><i>[Kafka Listener]</i><br/>Consome order.paid com controle em<br/>EVENTO_PROCESSADO e aciona emissão."]
        ISS_UC["<b>Caso de Uso de Emissão de Ingressos</b><br/><i>[Serviço de Domínio]</i><br/>Gera um INGRESSO por item do pedido,<br/>assina qr_token, cria PDF e grava OUTBOX."]
        PDF_GEN["<b>Gerador de PDF e QR Code Criptográfico</b><br/><i>[Componente de Domínio / Infra]</i><br/>Assina token com carimbo de tempo (HMAC/RSA),<br/>gera imagem QR Code e renderiza documento PDF."]
        NOT_UC["<b>Serviço de Despacho de Notificações</b><br/><i>[Caso de Uso]</i><br/>Envia e-mail com comprovante/PDF, controla<br/>tentativas em NOTIFICACAO e aciona WebSocket."]
        VAL_UC["<b>Caso de Uso de Validação de Acesso</b><br/><i>[Serviço de Domínio]</i><br/>Verifica assinatura do qr_token, marca<br/>INGRESSO = UTILIZADO e grava VALIDACAO_ENTRADA."]
        OUT_WRK_EMI["<b>Worker do Outbox (Emissão)</b><br/><i>[Scheduled Publisher]</i><br/>Publica eventos ticket.issued no Kafka."]

        EMI_REPO["<b>Repositório de Ingressos, Notificações e Outbox</b><br/><i>[Spring Data JPA / JDBC]</i><br/>Persiste INGRESSO, NOTIFICACAO, VALIDACAO_ENTRADA,<br/>OUTBOX e EVENTO_PROCESSADO."]
        FILE_ADA["<b>Adaptador de Armazenamento de PDF</b><br/><i>[Storage Adapter]</i><br/>Grava e lê arquivos PDF no volume dedicado."]
        SMTP_ADA["<b>Adaptador de E-mail (SMTP)</b><br/><i>[Spring Mail Sender]</i><br/>Despacha e-mails transacionais com anexos."]
    end

    APIGW -->|"HTTPS / REST"| SEC_EMI
    SEC_EMI --> TKT_CTRL
    APIGW <-->|"WebSocket (/ws/**)"| WS_GW

    TKT_CTRL --> ISS_UC
    TKT_CTRL --> VAL_UC
    VAL_UC --> EMI_REPO

    KAFKA -->|"Entrega order.paid"| PAID_CONS
    PAID_CONS -->|"Idempotente"| ISS_UC
    ISS_UC --> PDF_GEN
    PDF_GEN --> FILE_ADA
    ISS_UC --> EMI_REPO
    ISS_UC --> NOT_UC

    NOT_UC --> SMTP_ADA
    NOT_UC --> WS_GW
    NOT_UC --> EMI_REPO

    OUT_WRK_EMI --> EMI_REPO
    OUT_WRK_EMI -->|"Publica ticket.issued"| KAFKA

    EMI_REPO -->|"JDBC (ACID)"| PG_EMI
    FILE_ADA -->|"I/O"| PDFSTORE
    SMTP_ADA -->|"SMTP"| MAIL
```

| Componente | Responsabilidade interna | Histórias |
|---|---|---|
| **Consumidor de Pagamentos Confirmados** | Consome eventos `order.paid` do Kafka, garante idempotência via `EVENTO_PROCESSADO` e restrição única `UNIQUE(pedido_id, item_pedido_id)` em `INGRESSO`, impedindo duplicação de ingressos em reentregas | US-34 |
| **Caso de Uso de Emissão de Ingressos** | Para cada item do pedido pago, instancia a entidade `INGRESSO` com carimbo de tempo (`emitido_em`), aciona a geração do QR Code e do PDF, persiste o ingresso junto com o evento `ticket.issued` na `OUTBOX` e dispara a notificação | US-34, US-35 |
| **Gerador de PDF e QR Code Criptográfico** | Constrói o payload do ingresso (identificador, evento, assento, titular e `emitido_em`), gera a assinatura criptográfica (`qr_token`) com chave privada do serviço e renderiza o arquivo PDF | US-35 |
| **Serviço de Despacho de Notificações** | Registra e executa o envio do comprovante por e-mail na tabela `NOTIFICACAO` (isolando falhas do servidor SMTP com contador de `tentativas` e `ultimo_erro` sem afetar a emissão) e envia o evento em tempo real pelo WebSocket | US-36, US-37 |
| **Servidor / Handler WebSocket** | Mantém sessões WebSocket autenticadas via JWT com o navegador do comprador e empurra imediatamente a confirmação de pagamento e o link de download do ingresso assim que a emissão termina | US-37 |
| **Caso de Uso de Validação de Acesso** | Verifica a autenticidade do `qr_token` lido pelo Operador na portaria e aplica a restrição de entrada única (`INGRESSO.estado = UTILIZADO` e registro em `VALIDACAO_ENTRADA`) | Enunciado / US-05 |
| **Worker do Outbox (Emissão)** | Publica os eventos `ticket.issued` no Kafka para consumo pela Telemetria | US-31, US-34 |

---

### 5.5 Componentes — Serviço de Telemetria (`services/telemetria`)

```mermaid
flowchart TB
    APIGW["<b>API Gateway</b>"]
    PG_TEL[("<b>telemetria_db</b><br/><i>[PostgreSQL]</i>")]
    KAFKA[["<b>Cluster Kafka</b>"]]

    subgraph TEL_Svc["Serviço de Telemetria (Spring Boot)"]
        SEC_TEL["<b>Filtro de Segurança JWT & RBAC</b><br/><i>[Spring Security]</i><br/>Permite ingestão de navegação e restringe<br/>painéis a ORGANIZADOR, OPERADOR e ADMIN."]
        ING_CTRL["<b>Controlador de Ingestão de Navegação</b><br/><i>[REST Controller]</i><br/>Recebe eventos de navegação da SPA<br/>(visualização, seleção, início de checkout)."]
        DSH_CTRL["<b>Controlador de Painéis e Métricas</b><br/><i>[REST Controller]</i><br/>Expõe métricas agregadas de vendas/ocupação<br/>para o Organizador e saúde operacional."]

        ING_PUB["<b>Publicador Direto de Navegação</b><br/><i>[Kafka Producer]</i><br/>Valida e publica eventos de navegação direto<br/>no Kafka com baixa latência (sem outbox)."]
        DOM_CONS["<b>Consumidor de Eventos de Domínio e Navegação</b><br/><i>[Kafka Listener]</i><br/>Consome event.published, reservation.*, order.paid,<br/>ticket.issued e navegação com idempotência."]
        AGG_UC["<b>Agregador Contínuo de Métricas</b><br/><i>[Serviço de Domínio]</i><br/>Atualiza projeções EVENTO_REF/SETOR_REF e<br/>incrementa janelas de 1 min (vendas, receita, conversão)."]
        OPS_COL["<b>Coletor de Métricas Operacionais</b><br/><i>[Actuator / Micrometer Collector]</i><br/>Consolida indicadores de latência, taxa de erro,<br/>consumer lag do Kafka, pendências de Outbox e DLQ."]

        TEL_REPO["<b>Repositório de Séries e Janelas Analíticas</b><br/><i>[Spring Data JPA / JDBC]</i><br/>Persiste EVENTO_REF, SETOR_REF, EVENTO_NAVEGACAO,<br/>METRICA_JANELA, METRICA_SETOR_JANELA e EVENTO_PROCESSADO."]
    end

    APIGW -->|"HTTPS / REST"| SEC_TEL
    SEC_TEL --> ING_CTRL
    SEC_TEL --> DSH_CTRL

    ING_CTRL --> ING_PUB
    ING_PUB -->|"Publica navegação"| KAFKA

    KAFKA -->|"Entrega tópicos de domínio<br/>e de navegação"| DOM_CONS
    DOM_CONS --> AGG_UC
    AGG_UC --> TEL_REPO

    DSH_CTRL --> AGG_UC
    DSH_CTRL --> OPS_COL
    OPS_COL -.->|"Métricas de lag / tópicos"| KAFKA
    TEL_REPO -->|"JDBC (ACID)"| PG_TEL
```

| Componente | Responsabilidade interna | Histórias |
|---|---|---|
| **Controlador de Ingestão de Navegação** | Recebe eventos de interação do usuário na SPA (`VISUALIZACAO_EVENTO`, `SELECAO_ASSENTO`, `INICIO_CHECKOUT`) e responde imediatamente (`202 Accepted`) para não impactar a experiência de navegação | US-41 |
| **Publicador Direto de Navegação** | Despacha os eventos brutos de navegação diretamente para o tópico correspondente no Kafka. Conforme definido no modelo conceitual, este caminho dispensa Outbox por não haver escrita prévia em banco local | US-41 |
| **Consumidor de Eventos de Domínio e Navegação** | Consome os tópicos de domínio (`event.published`, `reservation.created`, `reservation.expired`, `reservation.cancelled`, `order.paid`, `ticket.issued`) e o tópico de navegação, garantindo idempotência via `EVENTO_PROCESSADO` | US-41, US-42 |
| **Agregador Contínuo de Métricas** | Mantém as referências `EVENTO_REF` e `SETOR_REF` e incrementa atomicamente as tabelas `METRICA_JANELA` e `METRICA_SETOR_JANELA` em janelas de 1 minuto (visitas, reservas, pedidos pagos, ingressos vendidos, receita, conversão e ocupação por setor) | US-42 |
| **Controlador de Painéis e Métricas** | Serve os dados analíticos filtrados por `organizador_usuario_id` para o Painel do Organizador e os indicadores técnicos para o Painel Operacional | US-43, US-44 |
| **Coletor de Métricas Operacionais** | Reúne métricas operacionais da plataforma (latência HTTP, erros, atraso de leitura dos grupos de consumo no Kafka — *consumer lag* — e volume em *Dead Letter Topics*) | US-44 |

---

## 6. Fluxos arquiteturais críticos

### 6.1 Reserva atômica de assentos e expiração estrita em 10 minutos

Este fluxo demonstra como o Serviço de Inventário absorve picos de leitura via Redis, garante **tolerância zero a sobre-venda** na alocação de assentos e assegura a devolução determinística dos lugares após 10 minutos caso o pagamento não ocorra.

```mermaid
sequenceDiagram
    autonumber
    actor CLI as Comprador (SPA)
    participant GW as API Gateway
    participant INV as Serviço de Inventário
    participant RED as Redis (Cache & Locks)
    participant DB_INV as inventario_db (PostgreSQL)
    participant KFK as Cluster Kafka

    CLI->>GW: GET /api/inventario/eventos/{id}/mapa
    GW->>INV: Encaminha consulta
    INV->>RED: Busca cache (inventario:catalogo:{id})
    alt Cache Hit
        RED-->>INV: Mapa e disponibilidade por setor
    else Cache Miss
        INV->>DB_INV: Consulta setores, lotes e assentos
        DB_INV-->>INV: Dados atualizados
        INV->>RED: Grava cache com TTL curto
    end
    INV-->>CLI: 200 OK (Mapa de assentos)

    CLI->>GW: POST /api/inventario/reservas (assentos / lote) + JWT
    GW->>INV: Valida JWT e encaminha requisição
    INV->>RED: Adquire lock curto do(s) assento(s)
    INV->>DB_INV: BEGIN TRANSACTION
    INV->>DB_INV: UPDATE assento SET estado='RESERVADO', versao=versao+1<br/>WHERE id IN (...) AND estado='LIVRE' (ou decrementa lote >= 0)
    alt Algum assento já ocupado ou lote esgotado
        INV->>DB_INV: ROLLBACK
        INV->>RED: Libera lock
        INV-->>CLI: 409 Conflict (Assento indisponível / Lote esgotado)
    else Todos os lugares alocados com sucesso
        INV->>DB_INV: INSERT INTO reserva (estado='ATIVA', expira_em=now()+10min)
        INV->>DB_INV: INSERT INTO outbox (tipo_evento='reservation.created')
        INV->>DB_INV: COMMIT
        INV->>RED: Invalida cache de disponibilidade e libera lock
        INV-->>CLI: 201 Created (reserva_id, expira_em)
        INV->>DB_INV: [Worker Outbox] Lê outbox pendente
        INV->>KFK: Publica reservation.created
    end

    Note over INV,DB_INV: Passados 10 minutos sem confirmação de pagamento (expira_em <= now())
    INV->>DB_INV: [Worker Expiração] BEGIN TRANSACTION (SELECT FOR UPDATE SKIP LOCKED)
    INV->>DB_INV: UPDATE reserva SET estado='EXPIRADA' WHERE id=reserva_id AND estado='ATIVA'
    INV->>DB_INV: UPDATE assento SET estado='LIVRE' / Repõe LOTE.quantidade_disponivel
    INV->>DB_INV: INSERT INTO outbox (tipo_evento='reservation.expired')
    INV->>DB_INV: COMMIT
    INV->>RED: Invalida cache de disponibilidade do setor
    INV->>KFK: [Worker Outbox] Publica reservation.expired
```

---

### 6.2 Checkout idempotente, Transactional Outbox, Emissão e WebSocket

Este fluxo demonstra a jornada desde o pagamento do pedido com `Idempotency-Key` até a emissão assíncrona do PDF/QR Code, o envio de e-mail e a notificação em tempo real via WebSocket, sem escrita dupla (*Dual-Write*).

```mermaid
sequenceDiagram
    autonumber
    actor CLI as Comprador (SPA)
    participant GW as API Gateway
    participant CHK as Serviço de Checkout
    participant DB_CHK as checkout_db (PostgreSQL)
    participant FIN as Gateway Financeiro
    participant KFK as Cluster Kafka
    participant INV as Serviço de Inventário
    participant EMI as Serviço de Emissão (c/ WebSocket)
    participant DB_EMI as emissao_db (PostgreSQL)
    participant VOL as Storage PDF
    participant SMTP as Servidor SMTP

    CLI->>GW: POST /api/checkout/pedidos/{id}/pagamentos<br/>Header: Idempotency-Key: <uuid>
    GW->>CHK: Encaminha requisição autenticada
    CHK->>DB_CHK: Registra CHAVE_IDEMPOTENCIA (EM_PROCESSAMENTO)
    CHK->>CHK: Pedido RESERVADO, mais de 60 s antes do prazo e circuito fechado?
    CHK->>DB_CHK: Transação 1: cria PAGAMENTO (PENDENTE) e PEDIDO -> AGUARDANDO (+ outbox)
    CHK->>FIN: Submete cobrança (Idempotency-Key = id do PAGAMENTO, timeout 3 s)
    FIN-->>CHK: 202 Accepted (gateway_transacao_id)
    CHK->>DB_CHK: Transação 2: grava o gateway_transacao_id e conclui CHAVE_IDEMPOTENCIA
    CHK-->>CLI: 202 Accepted (Pedido AGUARDANDO confirmação)
    Note over CHK,FIN: Timeout: 202 com o PAGAMENTO PENDENTE, resultado pelo webhook.<br/>Erro 5xx: PAGAMENTO FALHA, PEDIDO -> RESERVADO (PAGAMENTO_FALHOU), 502 e chave liberada.<br/>Circuito aberto: 503 antes da transação 1.

    CLI->>GW: Conecta canal WebSocket (/ws/pedidos/{id})
    GW->>EMI: Estabelece sessão WebSocket autenticada

    FIN->>CHK: POST /internal/webhooks/pagamentos (APROVADO)<br/>rede interna, X-Webhook-Assinatura: sha256=...
    CHK->>CHK: Confere a assinatura HMAC (senão 401)
    CHK->>DB_CHK: BEGIN TRANSACTION
    CHK->>DB_CHK: INSERT INTO evento_processado (webhookId)
    CHK->>DB_CHK: UPDATE pedido SET estado='PAGO' + INSERT historico_pedido (só até 10 s antes do prazo)
    CHK->>DB_CHK: UPDATE pagamento SET estado='APROVADO'
    CHK->>DB_CHK: INSERT INTO outbox (tipo_evento='order.paid', payload completo)
    CHK->>DB_CHK: COMMIT
    CHK-->>FIN: 200 OK
    Note over CHK,FIN: Aprovação tardia ou de pedido EXPIRADO: transição rejeitada (aceita = false),<br/>PAGAMENTO -> ESTORNO_PENDENTE e o Worker de Estorno pede o estorno ao gateway.

    CHK->>DB_CHK: [Worker Outbox] Lê registro pendente da OUTBOX
    CHK->>KFK: Publica order.paid (chave = pedido_id)
    CHK->>DB_CHK: Marca publicado_em na OUTBOX

    par Confirmação definitiva no Inventário
        KFK->>INV: Entrega order.paid (Consumer Group: inventario)
        INV->>INV: Em transação ACID: grava EVENTO_PROCESSADO,<br/>RESERVA -> CONFIRMADA e ASSENTO -> VENDIDO<br/>(se ATIVA e pagoEm antes de expira_em)
    and Emissão de Ingressos, E-mail e Push WebSocket
        KFK->>EMI: Entrega order.paid (Consumer Group: emissao)
        EMI->>EMI: Gera qr_token assinado e renderiza PDF com carimbo de tempo
        EMI->>VOL: Salva arquivo PDF (obtém pdf_ref)
        EMI->>DB_EMI: BEGIN TRANSACTION
        EMI->>DB_EMI: INSERT INTO evento_processado (id do evento)
        EMI->>DB_EMI: INSERT INTO ingresso (qr_token, pdf_ref, emitido_em)
        EMI->>DB_EMI: INSERT INTO notificacao (canal='EMAIL', estado='PENDENTE')
        EMI->>DB_EMI: INSERT INTO outbox (tipo_evento='ticket.issued')
        EMI->>DB_EMI: COMMIT
        EMI-->>CLI: Push WebSocket (Status: PAGO / Ingresso disponível para download)
        EMI->>SMTP: Envia e-mail com comprovante e PDF anexo
        EMI->>DB_EMI: UPDATE notificacao SET estado='ENVIADA'
        EMI->>KFK: [Worker Outbox] Publica ticket.issued
    end
```

---

## 7. Exigências do enunciado

| Exigência do enunciado | Onde e como a arquitetura atende |
|---|---|
| Estilo arquitetural baseado em microsserviços | Seções 1 e 4: cinco microsserviços independentes (`iam`, `inventario`, `checkout`, `emissao`, `telemetria`), cada um com banco próprio e deploy isolado |
| Provedor de identificação e autenticação (Keycloak) | Seções 3 e 5.1: Keycloak integrado ao Serviço de IAM e ao API Gateway via OIDC/JWKS, emitindo JWT stateless com papéis RBAC (`CLIENTE`, `ORGANIZADOR`, `OPERADOR`, `ADMIN`) e refresh tokens no Redis |
| Kafka como provedor de streaming em tempo real | Seções 4 e 6: cluster Apache Kafka intermediando os eventos de reservas, pedidos/pagamentos, emissão de ingressos e telemetria, acompanhado de UI de mensageria |
| Tolerância zero à sobre-venda (*zero overselling*) | Seções 2, 5.2 e 6.1: alocação atômica no PostgreSQL (`inventario_db`) por escrita condicional de versão/estado e decremento atômico de lote, auxiliada por locks no Redis, além de barreira final de unicidade em `INGRESSO` |
| Expiração estrita de reservas temporárias em 10 minutos | Seções 5.2 e 6.1: `RESERVA.expira_em` persistido no banco e processado pelo **Worker de Expiração de Reservas**, que devolve assentos/lotes e publica `reservation.expired` em uma única transação ACID |
| Máquina de estados finitos do pedido e `Idempotency-Key` | Seção 5.3: componente **Máquina de Estados do Pedido** (`CRIADO`, `RESERVADO`, `AGUARDANDO`, `PAGO`, `EXPIRADO`) e **Filtro de Idempotência HTTP** apoiado na tabela `CHAVE_IDEMPOTENCIA` |
| Tratamento de escrita dupla (*Dual-Write Dilemma*) | Seções 2, 5.2, 5.3, 5.4 e 6.2: padrão **Transactional Outbox** (`OUTBOX` + *Worker Outbox*) em todos os serviços produtores de eventos transacionais |
| Idempotência no consumo de mensageria | Seções 2 e 5.2 a 5.5: todos os consumidores Kafka e webhooks registram o identificador da mensagem na tabela `EVENTO_PROCESSADO` na mesma transação ACID do efeito de negócio |
| Emissão de ingressos em PDF com carimbo de tempo, QR Code e atualização em tempo real | Seções 5.4 e 6.2: **Serviço de Emissão e Notificações** gera PDF com `emitido_em` e `qr_token` assinado, envia comprovante por SMTP e notifica a SPA via **WebSocket** |
| Modelo C4 nos Níveis 1 (Contexto), 2 (Contêineres) e 3 (Componentes) | Seções 3, 4 e 5 deste documento |

---

## 8. Decisões arquiteturais e alinhamento entre documentos

Esta seção registra as decisões tomadas na arquitetura C4 (US-04) para responder aos pontos de integração com o Modelo de Dados Conceitual (`US-05` — [`modelo-dados-conceitual.md`](modelo-dados-conceitual.md)) e a Estrutura de Mensageria do Kafka (`US-06` — [`estrutura-mensageria-kafka.md`](estrutura-mensageria-kafka.md)):

| # | Ponto de decisão | Decisão adotada na Arquitetura C4 (US-04) |
|---|---|---|
| 1 | **Ordem entre Reserva e Pedido** (ponto 4 da seção 12 de `modelo-dados-conceitual.md`) | A **Reserva nasce primeiro** no Serviço de Inventário (`POST /api/inventario/reservas`). De posse do `reserva_id` ativo (válido por 10 minutos), a SPA solicita a criação do pedido no Serviço de Checkout (`POST /api/checkout/pedidos`), que consulta/valida a reserva e passa a acompanhar seu ciclo de vida pelos eventos `reservation.*` no Kafka. |
| 2 | **Armazenamento dos arquivos PDF de ingressos** (ponto 5 da seção 12 de `modelo-dados-conceitual.md`) | Os arquivos PDF gerados pelo Serviço de Emissão são armazenados em um **volume dedicado / Object Storage local** montado no contêiner do serviço (`PDFSTORE` no Nível 2), e o banco `emissao_db` guarda apenas o caminho/identificador lógico em `INGRESSO.pdf_ref`. O download pelo comprador passa pelo endpoint autenticado do Serviço de Emissão (`GET /api/emissao/ingressos/{id}/pdf`). |
| 3 | **Localização do Servidor WebSocket** | O servidor WebSocket é executado dentro do **Serviço de Emissão e Notificações (`services/emissao`)**, roteado pelo API Gateway (`/ws/**`). Como a Emissão é o serviço que conclui o fluxo assíncrono pós-pagamento (geração do ingresso e envio de comprovante), manter o WebSocket nesse contêiner evita um microsserviço adicional apenas para repasse de mensagens. |
| 4 | **Defesa em profundidade na autenticação JWT** | O **API Gateway** valida a assinatura e expiração do JWT na borda para rejeitar tráfego não autenticado cedo, e cada microsserviço atua como *OAuth2 Resource Server* validando localmente as *claims* (`sub` e papéis RBAC) via chaves públicas JWKS do Keycloak em cache, sem acoplamento síncrono com o Serviço de IAM. |
| 5 | **Corrida entre pagamento tardio e expiração da reserva** (ponto 1 da seção 12 de `modelo-dados-conceitual.md`) | Se um webhook de aprovação de pagamento chegar após a reserva já ter expirado e transicionado o pedido para `EXPIRADO`, a Máquina de Estados do Pedido rejeita a transição para `PAGO` (registrando a rejeição em `HISTORICO_PEDIDO` com `aceita = false`) e aciona o fluxo compensatório de estorno junto ao gateway financeiro, preservando a garantia de zero sobre-venda. Implementado na US-30 em três camadas ([design D1](../openspec/changes/archive/2026-12-02-us-30-pagar-pedido/design.md)): o pagamento só começa até 60 s antes do prazo; a aprovação só leva a `PAGO` até 10 s antes do prazo, e a tardia vai a estorno pelo Worker de Estorno; e o Inventário julga o prazo pelo `pagoEm` do `order.paid` (D2), deixando só um conflito residual (Kafka parado por mais que a margem), detectado por log e métrica e estornado à mão. |
| 6 | **Nomenclatura de eventos e tópicos Kafka** | Nas especificações e no modelo de dados (`US-05`), os tipos de evento (`eventType`) seguem a convenção canônica do backlog (`event.published`, `reservation.created`, `reservation.expired`, `reservation.cancelled`, `order.paid`, `ticket.issued`), transportados nos tópicos de domínio descritos no documento de mensageria Kafka (`US-06`), um tópico por agregado (`inventario.eventos`, `inventario.reservas`, `checkout.pedidos`, `emissao.ingressos`), utilizando o identificador do agregado (`evento_id`, `reserva_id` ou `pedido_id`) como chave de partição para preservar a ordem causal. |

---

## 9. Estado atual

| Item | Situação |
|---|---|
| Documentação da Arquitetura C4 (Níveis 1, 2 e 3) | Concluída neste documento (US-04) |
| Esqueleto dos 5 microsserviços Spring Boot, API Gateway e SPA | Implementado na US-11: serviços gerados de `services/_template/` com as camadas da seção 5 (regras verificadas por ArchUnit), `/actuator/health`, logs em JSON e Flyway com migração base; gateway com roteamento HTTP e WebSocket, CORS e `503` para serviço indisponível; SPA com rotas, layout e cliente HTTP. Validação de JWT e RBAC: ver a linha da US-14 |
| Autorização RBAC em todas as rotas (US-14) | Implementada: os cinco serviços validam o JWT pelo JWKS do Keycloak (assinatura, emissor e expiração) e convertem `realm_access.roles` em papéis. Matriz por prefixo de caminho, igual em todos: `/api/<servico>/admin/**` exige `ADMIN`, `/organizador/**` exige `ORGANIZADOR` e `/operador/**` exige `OPERADOR` (no IAM só há rotas de Admin), sem hierarquia entre papéis; as demais rotas aceitam qualquer token válido; públicas só a saúde, o catálogo e as imagens do Inventário, a sessão do IAM e a coleta de navegação da Telemetria (`POST /api/telemetria/navegacao`, US-41). Sem token, `401`; papel insuficiente, `403`; evento de outro Organizador, `404`. O gateway valida o token quando ele vem (`401` na borda, com CORS) e deixa a requisição sem token e a matriz de papéis para o serviço, o que difere em parte da decisão 4 da seção 8 ("rejeitar tráfego não autenticado cedo"). A SPA esconde menus e protege `/admin`, `/organizador` e `/operador` por papel. Spec: [`autorizacao-rbac`](../openspec/specs/autorizacao-rbac/spec.md) |
| Gestão de usuários e papéis (US-16) | Implementada no IAM e na SPA: o Admin busca as contas do Keycloak por nome ou e-mail com paginação, dá e tira `OPERADOR` e `ADMIN` (`ORGANIZADOR` só pelo credenciamento) e bloqueia ou desbloqueia contas em `/api/iam/admin/usuarios`, com a página `/admin/usuarios`. O bloqueio desabilita a conta e encerra as sessões no Keycloak antes de gravar `USUARIO.estado`; o login e a renovação da sessão passam a ser recusados, e o access token já emitido vale até expirar (no máximo 5 minutos). As alterações chegam à auditoria pela importação da US-17. Spec: [`gestao-usuarios`](../openspec/specs/gestao-usuarios/spec.md) |
| Documento do ingresso (US-35) | Implementado na Emissão, sem consumidor nem rota ainda: o caso de uso `DocumentoIngressoService` gera o código do ingresso, o `qr_token` (JWS com HMAC-SHA256, chave em `INGRESSO_TOKEN_SECRET`) e o PDF com o QR Code e o carimbo de tempo da emissão (Apache PDFBox e ZXing), gravado uma única vez no volume `ingressos-pdf`. A US-34 vai chamá-lo ao consumir `order.paid`. O "carimbo de tempo" foi interpretado como o instante da emissão impresso e assinado, sem autoridade de tempo externa (RFC 3161; design D4 da US-35). Spec: [`ingresso-pdf`](../openspec/specs/ingresso-pdf/spec.md) |
| Orquestração `docker-compose.yml` (PostgreSQL, Redis, Kafka, Kafka UI, Mailpit, Keycloak, serviços, gateway e SPA) | Implementada na US-09: [`docker-compose.yml`](../docker-compose.yml) com healthcheck em todos os contêineres de longa duração e `depends_on` conforme o Nível 2, bancos isolados por serviço, tópicos e realm `eventflow` criados na subida; verificada por [`scripts/check-environment.sh`](../scripts/check-environment.sh). Os serviços ainda não usam Kafka, Redis nem Keycloak: as variáveis de conexão já são passadas e ficam reservadas para as histórias da R1 e R2 |
| Ingestão de eventos de navegação e compra na Telemetria (US-41) | Implementada: `POST /api/telemetria/navegacao` pública (JWT opcional, `202 Accepted`, publicação direta com `acks=1` sem outbox), SDK em lote na SPA (`frontend/src/api/telemetria.ts`) e consumidores Kafka idempotentes (`evento_processado`, retry exponencial e DLT) para os cinco tópicos em `services/telemetria/`. Specs: [`ingestao-telemetria`](../openspec/specs/ingestao-telemetria/spec.md) e [`spa-telemetria`](../openspec/specs/spa-telemetria/spec.md) |
| Agregação contínua de métricas na Telemetria (US-42) | Implementada: `AgregadorMetricasService` na mesma transação ACID de `evento_processado`, janelas de 1 minuto por *event time* (`metrica_janela` e `metrica_setor_janela`), cálculo de acumulado, conversão visita→compra e ocupação por setor, e broadcast pós-commit via WebSocket em `/api/telemetria/organizador/eventos/{eventoId}/ws`. Spec: [`agregacao-metricas`](../openspec/specs/agregacao-metricas/spec.md) |
| Painel de vendas do Organizador (US-43) | Implementado: `OrganizadorMetricasController` (`GET /api/telemetria/organizador/eventos` e `GET /api/telemetria/organizador/eventos/{eventoId}/metricas`) restrito ao `organizador_usuario_id` dono (`404` para evento alheio), WebSocket com `?access_token=` e validação de propriedade (`POLICY_VIOLATION`), e tela `/organizador` na SPA (`OrganizadorDashboardPage.tsx` + `src/api/painelOrganizador.ts`) atualizada em tempo real sem recarregar. Spec: [`painel-organizador`](../openspec/specs/painel-organizador/spec.md) |
| Simulador de gateway de pagamento (US-29) | Implementado em `services/simulador-pagamento/` (porta 8086, estado em memória, sem JWT e sem rota no API Gateway), com o contrato da seção 3.3: cobrança com `Idempotency-Key`, resultado por cartão de teste ou por configuração (aprovado, recusado, atraso, erro) e webhook assíncrono com `webhookId` estável, novas tentativas e reenvio manual. No Compose, sem dependências de subida; o Checkout o chama por `PAGAMENTO_GATEWAY_URL` (US-30). A US-30 acrescentou o estorno e a assinatura HMAC do webhook. Spec: [`simulador-pagamento`](../openspec/specs/simulador-pagamento/spec.md) |
| Pagamento do pedido (US-30) | Implementado no Checkout: `POST /api/checkout/pedidos/{id}/pagamentos` com `Idempotency-Key`, chamada ao simulador com timeout e circuit breaker (Resilience4j), webhook interno `POST /internal/webhooks/pagamentos` autenticado por HMAC-SHA256 e idempotente por `webhookId`, prazos de início (60 s) e de aprovação (10 s) e estorno da aprovação tardia por um worker; tabela `pagamento` (`V6__pagamento.sql`). O Inventário passou a julgar o prazo pelo `pagoEm`. Decisões no [`design.md`](../openspec/changes/archive/2026-12-02-us-30-pagar-pedido/design.md). Spec: [`pagamento-pedido`](../openspec/specs/pagamento-pedido/spec.md) |
| Painel operacional da plataforma (US-44) | Implementado: `/actuator/prometheus` com histogramas HTTP nos 5 serviços e no gateway, gauge `eventflow_outbox_pending` nos produtores de Outbox, `kafka-exporter`, `prometheus` (`:9090`) e `grafana` (`:3001`, datasource e dashboard pré-configurados) no `docker-compose.yml`, API operacional na Telemetria (`GET /api/telemetria/operador/painel` e `/admin/painel`) e tela na SPA (`/operador` e `/admin/operacional`). Spec: [`painel-operacional`](../openspec/specs/painel-operacional/spec.md) |
| Implementação dos demais componentes de domínio, Outbox, consumidores Kafka e WebSocket | Em andamento (previsto nas Releases R1 e R2 — Épicos E2 a E8) |

A implementação física dos contêineres e componentes descritos aqui será realizada a partir das histórias do épico E1 (fundação técnica) e dos épicos funcionais E2 a E8 no Trello. Este documento deverá ser atualizado nos Pacotes 3 e 4 caso ocorram ajustes de design durante o desenvolvimento.

---

## 10. Relação com os demais documentos

Este documento é um item de configuração do projeto e segue as regras de versionamento e revisão de [`processo-gcs.md`](processo-gcs.md). Por pertencer ao épico E0 (documentação de arquitetura), a história US-04 segue diretamente o fluxo de branch e Pull Request do GCS, conforme [`processo-desenvolvimento-ia.md`](processo-desenvolvimento-ia.md).

- **Modelo de Dados Conceitual (`docs/modelo-dados-conceitual.md` — US-05):** detalha as entidades de negócio e as tabelas técnicas (`OUTBOX`, `EVENTO_PROCESSADO`, `CHAVE_IDEMPOTENCIA`) de cada um dos cinco bancos (`iam_db`, `inventario_db`, `checkout_db`, `emissao_db`, `telemetria_db`) representados no Nível 2 e manipulados pelos repositórios do Nível 3.
- **Estrutura de Mensageria do Kafka ([`estrutura-mensageria-kafka.md`](estrutura-mensageria-kafka.md) — US-06):** especifica os tópicos, partições, grupos de consumo, *Dead Letter Topics* e payloads JSON que trafegam pelo cluster Apache Kafka representado nos Níveis 2 e 3.
- **Pipeline de Desenvolvimento (`docs/pipeline-desenvolvimento.md` — US-07):** define os estágios automatizados de lint, compilação, testes unitários (cobertura ≥ 70% nos componentes de domínio do Nível 3), testes de integração com Testcontainers (PostgreSQL, Kafka e Redis do Nível 2), build de imagens Docker e *smoke test* via Docker Compose.
