# EventFlow

Plataforma distribuída de bilhetagem, reserva e acesso para megaeventos, com tolerância zero a sobre-venda, expiração estrita de reservas temporárias (10 minutos) e emissão segura de ingressos, projetada para suportar picos de tráfego (*flash crowd*) na abertura de vendas.

Projeto integrador da disciplina de Construção de Software.

## Disciplina

| | |
|---|---|
| **Instituição** | Pontifícia Universidade Católica do Rio Grande do Sul (PUCRS) — Escola Politécnica |
| **Disciplina** | Construção de Software |
| **Semestre** | 2026/2 |
| **Turma** | 330 |

## Integrantes

- Artur Kalil Côrrea
- Gabriella Luísa Schmidt
- Guilherme Guimarães Santos
- Lucas Goettert Lopes
- Lucas Merlini Marchese

## Materiais

| Material | Onde |
|---|---|
| Enunciado | [`docs/enunciado`](docs/enunciado/Projeto_Final_Construcao_Software-2026-2.pdf) |
| Documento de Visão | [Claude Doc](https://claude.ai/artifact/1i3si4nN7UnHukWLWpjTgo) |
| Mockups e mapa de navegação | [Figma](https://www.figma.com/design/l8cGIRQNOdE1IAtMQbvBh2/EventFlow-%C2%B7-Mockups) |
| Backlog (épicos e histórias) | [Trello](https://trello.com/b/6ac58316e74757d9bd4e0b94) |
| Backlog (formato story mapping) | [`docs/backlog`](docs/backlog/Eventflow.png) |
| Modelo de dados conceitual | [`docs/modelo-dados-conceitual.md`](docs/modelo-dados-conceitual.md) |
| Arquitetura (Modelo C4) | [`docs/arquitetura-c4.md`](docs/arquitetura-c4.md) |
| Estrutura de mensageria (Kafka) | [`docs/estrutura-mensageria-kafka.md`](docs/estrutura-mensageria-kafka.md) |
| Processo de desenvolvimento (IA + SDD) | [`docs/processo-desenvolvimento-ia.md`](docs/processo-desenvolvimento-ia.md) |
| Processo de GCS (branches, revisão, merge) | [`docs/processo-gcs.md`](docs/processo-gcs.md) |
| Pipeline de desenvolvimento (CI/CD) | [`docs/pipeline-desenvolvimento.md`](docs/pipeline-desenvolvimento.md) |

## Ambiente local

Todo o sistema sobe com o [`docker-compose.yml`](docker-compose.yml) da raiz (US-09): PostgreSQL, Redis, Kafka, Kafka UI, Mailpit, Keycloak, os cinco serviços, o simulador de gateway de pagamento, o API Gateway e a SPA.

### Requisitos

- Docker com o plugin Compose v2 ou mais recente.
- Memória: o ambiente completo usa de 3,5 a 4,5 GB; recomenda-se reservar 6 GB ao Docker.
- Portas livres no host: 3000, 5432, 6379, 8025, 1025, 8080 a 8086, 8090, 8180 e 9094.

### Subir

```bash
cp .env.example .env          # só na primeira vez; senhas fictícias de desenvolvimento
docker compose up -d --wait   # termina quando todos os contêineres estão saudáveis
```

A primeira subida constrói as imagens dos serviços (com o download das dependências Maven e npm) e baixa as imagens externas, o que leva alguns minutos. Com o cache do Docker, uma subida do zero leva cerca de 1 minuto e meio.

Sem o `.env`, ou sem uma de suas senhas, o Compose recusa a subida e cita a variável que falta.

### Verificar

```bash
scripts/check-environment.sh          # saúde, dependências, bancos, tópicos, realm, CORS e SPA
scripts/check-environment.sh --full   # também derruba contêineres e recria volumes (apaga os dados locais)
```

O script confere o ambiente contra a spec [`ambiente-local`](openspec/specs/ambiente-local/spec.md) e para na primeira falha.

### Acessar

| Componente | Endereço | Acesso |
|---|---|---|
| SPA | http://localhost:3000 | — |
| API Gateway | http://localhost:8080 | Rotas `/api/<servico>/**` e `/ws/**` |
| Serviços | http://localhost:8081 (iam) a http://localhost:8085 (telemetria) | `/actuator/health` |
| Simulador de pagamento | http://localhost:8086 | `/api/simulador-pagamento/**`, contrato no [README do serviço](services/simulador-pagamento/README.md) |
| Keycloak (console e OIDC) | http://localhost:8180 | `KEYCLOAK_ADMIN_USER` e `KEYCLOAK_ADMIN_PASSWORD` do `.env`; realm `eventflow` |
| Kafka UI | http://localhost:8090 | — |
| Mailpit (e-mails recebidos) | http://localhost:8025 | SMTP em `localhost:1025` |
| PostgreSQL | `localhost:5432` | Banco `<servico>_db`, usuário `<servico>`, senha `<SERVICO>_DB_PASSWORD` do `.env` |
| Redis | `localhost:6379` | `REDIS_PASSWORD` do `.env` |
| Kafka | `localhost:9094` (host) e `kafka:9092` (contêineres) | — |

Detalhes de cada componente de infraestrutura (bancos, tópicos, realm e emissor dos tokens) estão em [`infra/README.md`](infra/README.md).

### Dados de teste

O ambiente sobe vazio. Com ele de pé, `scripts/seed.sh` cria usuários e eventos pelas APIs (Keycloak, IAM e Inventário), passando pelas mesmas regras, outbox e eventos de um usuário real. Ele precisa de `curl` e `jq`, e pode rodar de novo: mantém o que já existe e redefine as senhas. As datas são relativas ao dia em que roda.

```bash
scripts/seed.sh
```

Todos os usuários entram na SPA com a senha `Eventflow@2026` (ou a de `SEED_SENHA`):

| E-mail | Papéis | Para testar |
|---|---|---|
| `admin@example.com` | `ADMIN` | Usuários, organizadores, auditoria e painel operacional (`/admin`) |
| `operador@example.com` | `OPERADOR` | Painel operacional (`/operador`) |
| `organizador@example.com` | `ORGANIZADOR` | Eventos, mapas, lotes e painel de vendas (`/organizador`); credenciamento aprovado |
| `organizador.pendente@example.com` | `CLIENTE` | Credenciamento `PENDENTE`, para o Admin aprovar em `/admin/organizadores` |
| `cliente@example.com`, `cliente2@example.com` | `CLIENTE` | Catálogo, reservas e pedidos |

Os eventos ficam em [`scripts/seed/eventos.json`](scripts/seed/eventos.json), todos do `organizador@example.com`:

| Evento | Situação |
|---|---|
| Festival Aurora | Pista e dois setores numerados; o 1º lote da pista vira o 2º em 5 dias |
| Noite de Stand-up | 12 lugares de pista, para esgotar rápido |
| Conferência Dev Sul | Lote promocional de 10 lugares; esgotado, libera o regular |
| Orquestra ao Ar Livre | Um setor de pista com 1000 lugares |
| Turnê Horizonte | Publicado com a venda ainda fechada: aparece no catálogo e recusa reservas |
| Show Acústico (rascunho) | Rascunho sem imagem, mapa nem lote: só na área do Organizador |

A SPA ainda não reserva nem paga. `scripts/compra-teste.sh` faz a compra pelas APIs: reserva de lugares de pista, pedido com `Idempotency-Key` e pagamento no simulador. Depois espera o webhook e a confirmação no Inventário e imprime os ids e os links para acompanhar (a reserva na SPA, a Kafka UI e o Grafana):

```bash
scripts/compra-teste.sh                                   # 2 lugares do Festival Aurora, pagamento aprovado
scripts/compra-teste.sh --cartao 4000000000000002         # pagamento recusado: o pedido volta a RESERVADO
scripts/compra-teste.sh --ate reserva                     # só a reserva, para ver o prazo e cancelar na SPA
scripts/compra-teste.sh --evento 'Noite de Stand-up' --quantidade 10 --cliente cliente2@example.com
```

As opções estão no cabeçalho do script, e os cartões de teste, no [README do simulador](services/simulador-pagamento/README.md#cartões-de-teste). Para recomeçar do zero, `docker compose down -v`, subir de novo e rodar o seed. O smoke test do CI roda o seed duas vezes e uma compra, então os scripts acompanham as APIs.

### Desenvolver um serviço fora do contêiner

Suba o serviço pelo Compose, que traz junto as dependências dele, e pare só o contêiner do serviço, que usa a mesma porta. Depois rode o serviço pela IDE ou pelo Maven, como no README de cada serviço:

```bash
docker compose up -d --wait inventario && docker compose stop inventario
cd services/inventario && set -a && source .env.example && set +a && ./mvnw spring-boot:run
```

Para a SPA, `npm run dev` em `frontend/` usa a porta 5173, que o gateway do Compose já aceita no CORS.

Para subir só a infraestrutura, sem nenhum serviço: `docker compose up -d --wait postgres redis kafka-init kafka-ui mailpit keycloak`.

### Derrubar

```bash
docker compose down      # para e remove os contêineres; bancos, tópicos e realm são preservados
docker compose down -v   # também apaga os volumes: a próxima subida recria tudo do zero
```

Mudanças em [`infra/postgres/init-databases.sh`](infra/postgres/init-databases.sh), nas senhas do `.env`, em [`infra/kafka/create-topics.sh`](infra/kafka/create-topics.sh) (partições ou retenção) ou em [`infra/keycloak/eventflow-realm.json`](infra/keycloak/eventflow-realm.json) só valem depois de um `docker compose down -v`.
