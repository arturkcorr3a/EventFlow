# Pipeline de Desenvolvimento — EventFlow

> Atende ao item do Pacote 2 "Descrição esquemática da Pipeline de desenvolvimento" e ao requisito de CI do enunciado: pipeline automatizada no GitHub Actions executando linters, testes e compilação a cada Pull Request ou merge na branch `develop`.

## 1. Visão geral

A pipeline é o caminho automatizado que o código percorre desde o commit numa branch de tarefa até virar uma imagem Docker integrada e validada. Ela é a parte executada pela máquina do processo de GCS: as regras humanas (branches, revisão, merge, tags de entrega) ficam em [`processo-gcs.md`](processo-gcs.md), e a pipeline garante que nenhum código chegue a `develop` ou `main` sem passar por lint, compilação e testes.

No ciclo SDD descrito em [`processo-desenvolvimento-ia.md`](processo-desenvolvimento-ia.md), a pipeline corresponde ao **Passo 5 — Verificação**: os cenários QUANDO/ENTÃO das specs OpenSpec viram testes, e a pipeline os executa a cada PR.

| Item | Escolha |
|---|---|
| Plataforma de CI/CD | GitHub Actions |
| Backend | Java com Spring Boot, um projeto por microsserviço |
| Build | Maven (wrapper `./mvnw`) |
| Lint | Spotless (formatação) e Checkstyle (estilo); ESLint na SPA |
| Testes unitários | JUnit 5, Mockito e ArchUnit (regras de camadas); Vitest e Testing Library na SPA |
| Testes de integração | Testcontainers (PostgreSQL, Kafka, Redis) |
| Cobertura | JaCoCo, mínimo de 70% no pacote de domínio |
| Contêineres | Docker (Dockerfile multi-stage por serviço) e Docker Compose |
| Registro de imagens | GitHub Container Registry (GHCR) |
| Gestão de tarefas | Trello |

## 2. Fluxo de branches e gatilhos

As branches, a nomenclatura e as estratégias de merge estão definidas em [`processo-gcs.md`](processo-gcs.md) (seções 3, 7 e 9). Em resumo, do ponto de vista da pipeline:

- **Branch de tarefa** (`tipo/US-nn-descricao`): criada a partir de `develop`; integrada por PR com **squash merge**.
- **`develop`**: integração; recebe os PRs de tarefa.
- **`main`**: entregas; recebe `develop` por PR com **merge commit**, e cada entrega é marcada com uma tag anotada `pacote-N-vM`.

```mermaid
gitGraph
    commit id: "inicial"
    branch develop
    checkout develop
    commit id: "setup"
    branch feat/US-23-reserva-assentos
    checkout feat/US-23-reserva-assentos
    commit id: "parte 1"
    commit id: "parte 2"
    checkout develop
    commit id: "feat: US-23 (squash)" type: HIGHLIGHT
    branch docs/US-07-processo-gcs
    checkout docs/US-07-processo-gcs
    commit id: "texto"
    checkout develop
    commit id: "docs: US-07 (squash)" type: HIGHLIGHT
    checkout main
    merge develop id: "Entrega" tag: "pacote-2-v1"
```

Nos commits destacados, a pipeline já validou o PR e outro integrante o aprovou antes do squash. A pipeline reage a quatro eventos:

| Evento | Quando acontece | O que roda |
|---|---|---|
| `pull_request` para `develop` | PR de uma branch de tarefa | Validação completa (seção 3), sem publicar nada |
| `push` em `develop` | Squash merge de um PR | Validação completa e publicação das imagens com a tag `develop` |
| `pull_request` para `main` | PR de entrega (`develop` → `main`) | Validação completa, sem publicar nada |
| `push` de tag `pacote-*` | Entrega de um pacote, marcada em `main` | Publicação das imagens com a tag da entrega e criação de uma GitHub Release com o registro da entrega |

## 3. Estágios da pipeline

```mermaid
flowchart LR
    T([PR ou merge<br/>em develop]) --> C[0. Detectar mudanças<br/>e validar título do PR]
    C --> L[1. Lint<br/>Spotless + Checkstyle<br/>ESLint na SPA]
    L --> B[2. Compilação<br/>mvnw compile]
    B --> U[3. Testes unitários<br/>JUnit + JaCoCo ≥ 70%]
    B --> I[4. Testes de integração<br/>Testcontainers:<br/>PostgreSQL, Kafka, Redis]
    U --> D[5. Build das imagens<br/>Docker]
    I --> D
    D --> S[6. Smoke test<br/>docker compose up<br/>+ healthchecks]
    S --> P{Evento?}
    P -->|PR| R([Check ci-ok no PR:<br/>libera revisão e merge])
    P -->|merge em develop<br/>ou tag pacote-*| G([7. Publicação<br/>imagens no GHCR])
```

Os estágios 1 a 5 rodam **por serviço**, numa matriz do GitHub Actions. Cada microsserviço (IAM, Inventário, Checkout, Emissão, Telemetria), o API Gateway e a SPA são um item da matriz, e o estágio 0 filtra a matriz para executar apenas os serviços cujos arquivos mudaram no PR. Os estágios 6 e 7 rodam uma vez para o sistema inteiro.

Um PR só de documentação não altera nenhum serviço, então os estágios 1 a 6 são pulados, como prevê a seção 8 do processo de GCS. Para que isso não trave o merge, a proteção de branch exige um único check agregador, `ci-ok`, que passa quando todos os estágios aplicáveis passaram ou foram pulados por falta de mudança, e falha se qualquer um falhou.

| # | Estágio | Ferramenta e comando indicativo | Bloqueia o PR quando | Artefato gerado |
|---|---|---|---|---|
| 0 | Detectar mudanças e validar título do PR | `dorny/paths-filter` sobre `services/<nome>/**` e `frontend/**`; verificação do título no formato `tipo: US-nn descricao` | Título do PR fora do formato, pois ele vira a mensagem do squash | Lista de serviços alterados |
| 1 | Lint | `./mvnw -B spotless:check checkstyle:check`; `npm run lint` na SPA | Código fora do padrão de formatação ou estilo | Relatório do Checkstyle |
| 2 | Compilação | `./mvnw -B compile`; `npm run build` na SPA | Erro de compilação | — |
| 3 | Testes unitários | `./mvnw -B test` com JaCoCo (`jacoco:check`) | Teste falhando ou cobertura do pacote de domínio abaixo de 70% | Relatório de testes e de cobertura |
| 4 | Testes de integração | `./mvnw -B verify` (Failsafe) com Testcontainers | Teste de integração falhando | Relatório de testes |
| 5 | Build das imagens | `docker build` com o Dockerfile de cada serviço | Falha no build da imagem | Imagem local (não publicada em PR) |
| 6 | Smoke test | `docker compose up -d --wait` e consulta a `/actuator/health` de cada serviço | Algum contêiner não fica saudável | Logs do Compose |
| 7 | Publicação | `docker push` para `ghcr.io/arturkcorr3a/eventflow-<serviço>` | — (só roda após merge ou tag) | Imagens com tags `develop`, `sha` ou `pacote-N-vM` |

### 3.1 Por que essa ordem

- **Falhar cedo e barato**: lint e compilação levam segundos e evitam gastar minutos de testes com código que nem compila.
- **Unitários e integração em paralelo**: os dois dependem só da compilação. Os testes de integração são os mais lentos, porque sobem contêineres reais, então rodá-los em paralelo reduz o tempo total.
- **Smoke test com o Compose real**: garante que o `docker-compose.yml` exigido pelo enunciado continua subindo o ambiente completo (backend, frontend, PostgreSQL, Redis, Kafka, UI do Kafka e Keycloak) a cada mudança, e não só no dia da entrega.
- **Publicação só depois do merge**: imagens de PR não são publicadas, então o registro só contém código revisado.

### 3.2 Testes e o enunciado

| Exigência do enunciado | Onde é atendida |
|---|---|
| Testes unitários das máquinas de estado com ≥ 70% de cobertura de domínio | Estágio 3, com a regra do JaCoCo restrita ao pacote de domínio de cada serviço |
| Testes de integração com Testcontainers reais (PostgreSQL, Kafka, Redis) | Estágio 4; o runner do GitHub Actions já tem Docker disponível |
| Linters, testes e compilação a cada PR ou merge em `develop` | Estágios 1 a 4, disparados pelos eventos da seção 2 |
| Testes de carga (bônus) | Fora da pipeline obrigatória; workflow separado disparado manualmente (`workflow_dispatch`) |

## 4. Proteção das branches

A seção 6 do processo de GCS define a proteção de `main` e `develop`: merge só por PR, pelo menos 1 aprovação de outro integrante, sem push direto e sem force push. A pipeline acrescenta a essas regras:

- **Check obrigatório `ci-ok`** (seção 3) nas duas branches.
- **Descarte de aprovações antigas** quando chegam novos commits, o que automatiza a regra do GCS de que alterações relevantes após a aprovação voltam ao revisor.
- **Estratégias de merge habilitadas no repositório**: squash e merge commit, como exige a seção 7 do GCS; o rebase merge fica desabilitado.

## 5. Estrutura de arquivos prevista

```
.github/
└── workflows/
    ├── ci.yml          # estágios 0 a 6 (PR e push em develop/main)
    ├── release.yml     # estágio 7 para tags pacote-* (imagens da entrega + GitHub Release)
    └── carga.yml       # testes de carga, disparo manual (bônus)
scripts/
└── new-service.sh      # gera um serviço a partir de services/_template/
services/
├── _template/          # modelo dos serviços de domínio (não é compilado diretamente)
├── gateway/            # API Gateway (Spring Cloud Gateway)
├── iam/                # um projeto Spring Boot por serviço, cada um com mvnw e Dockerfile
├── inventario/
├── checkout/
├── emissao/
└── telemetria/
frontend/               # SPA (React, Vite), com Dockerfile
docker-compose.yml
```

## 6. Estado atual

| Item | Situação |
|---|---|
| Workflows do GitHub Actions | Não implementado |
| Projetos Spring Boot dos serviços, gateway e SPA | Implementados na US-11. Os comandos dos estágios 1 a 5 já rodam localmente: `./mvnw spotless:check checkstyle:check verify` (com JaCoCo exigindo 70% no pacote `domain` e Failsafe para os testes de integração com Testcontainers) e `docker build` em cada serviço; `npm run lint`, `npm test` e `npm run build` na SPA |
| `docker-compose.yml` | Implementado na US-09. O estágio 6 pode rodar `docker compose up -d --wait` e [`scripts/check-environment.sh`](../scripts/check-environment.sh), que confere a saúde de todos os contêineres, `/actuator/health` de cada serviço, bancos, tópicos, realm do Keycloak, CORS e SPA. O `--full` do script (cenários destrutivos) fica fora da pipeline |
| Proteção das branches no GitHub | Configurada no ruleset `Main Protection` para `main` e `develop`: PR obrigatório com 1 aprovação, descarte de aprovações antigas, sem force push, sem exclusão da branch e apenas squash ou merge commit. Falta exigir o check `ci-ok`, o que depende dos workflows |

A implementação é feita pelas histórias do épico E1 (fundação técnica) no Trello. Este documento deve ser atualizado nos Pacotes 3 e 4 para refletir os jobs reais.
