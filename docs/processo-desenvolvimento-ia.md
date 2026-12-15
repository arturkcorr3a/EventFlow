# Processo de Desenvolvimento Suportado por IA — EventFlow

> Atende ao item do enunciado "Documentação do Processo de Desenvolvimento de Software utilizado": suportado por IA, com ciclo de desenvolvimento, ferramentas, agentes e specs utilizadas.

## 1. Visão geral

O EventFlow é desenvolvido com **SDD (Spec-Driven Development)** dentro de um ciclo de **sprints curtas**: nenhuma funcionalidade é implementada sem antes existir uma especificação escrita, revisada e aprovada pelo grupo, e o trabalho é planejado, acompanhado e revisado em sprints alinhadas às entregas da disciplina. As specs ficam versionadas no repositório e são a fonte de verdade tanto para os desenvolvedores quanto para os agentes de IA.

| Item | Escolha |
|---|---|
| Ciclo | Scrum enxuto: sprints de 2 semanas, com o quadro do Trello como Kanban (seção 3) |
| Metodologia | SDD (Spec-Driven Development) |
| Framework de specs | [OpenSpec](https://github.com/Fission-AI/OpenSpec) |
| Agentes de IA | Claude Code (terminal) e Google Antigravity (IDE agêntica) |
| Origem do trabalho | Backlog em Story Mapping no Trello (épicos E*, histórias US-xx, releases R0–R2) |
| Versionamento e CI | Git, GitHub e GitHub Actions, conforme [`processo-gcs.md`](processo-gcs.md) e [`pipeline-desenvolvimento.md`](pipeline-desenvolvimento.md) |

## 2. O que é SDD

No desenvolvimento tradicional assistido por IA, o desenvolvedor descreve o que quer num prompt e o agente gera código. O resultado depende do histórico da conversa, que se perde, e o "porquê" de cada decisão não fica registrado.

No SDD a ordem se inverte:

1. **Especificar** o comportamento esperado (requisitos e cenários verificáveis).
2. **Planejar** como implementar (design técnico e lista de tarefas).
3. **Implementar** com o agente seguindo a spec e as tarefas.
4. **Verificar** que o código atende aos cenários da spec (testes).
5. **Consolidar** a spec aprovada como documentação viva do sistema.

Vantagens para o projeto:

- **Contexto persistente**: qualquer agente (ou integrante do grupo) lê a spec e entende o que deve ser feito, sem depender de conversas anteriores.
- **Rastreabilidade**: cada mudança liga história do backlog → spec → tarefas → código → testes.
- **Revisão antes do código**: discute-se o comportamento (ex.: o que acontece quando a reserva expira) antes de gastar tempo implementando.
- **Agentes intercambiáveis**: Claude Code e Antigravity trabalham sobre os mesmos arquivos, então a ferramenta pode variar por tarefa sem perder consistência.

## 3. Ciclo de desenvolvimento

### 3.1 Modelo

O grupo adota um **Scrum enxuto**: o trabalho é organizado em sprints de **2 semanas**, com ritos curtos e sem papéis fixos de Scrum Master ou Product Owner. A escolha considera que a disciplina tem entregas com data fixa (os pacotes do Moodle) e que os integrantes não têm dedicação integral, o que torna inviáveis reuniões diárias e sprints de uma semana.

Dentro da sprint, o fluxo de cada história segue o Kanban do Trello, marcado por etiquetas de status (seção 3.5). As releases do Story Mapping definem o que entra em cada conjunto de sprints:

| Release | Escopo | Entrega |
|---|---|---|
| R0 | Fundação e documentação | Pacotes 1 e 2 |
| R1 | Compra ponta a ponta | Pacote 3 (checkpoint) |
| R2 | Tempo real, telemetria e governança | Pacote 4 (produto completo) |

A última sprint antes de cada entrega termina com a consolidação descrita no processo de GCS: PR de `develop` para `main` e tag `pacote-N-vM`.

### 3.2 Papéis

| Papel | Quem | Responsabilidade |
|---|---|---|
| Time | Os cinco integrantes | Planejar, especificar, implementar, revisar e decidir em conjunto o que entra no produto, fazendo também o papel de Product Owner a partir do enunciado |
| Facilitador da sprint | Um integrante, em rodízio a cada sprint | Conduzir os ritos, manter o quadro do Trello atualizado e consolidar a entrega quando a sprint fechar um pacote |
| Agentes de IA | Claude Code e Antigravity | Gerar specs, tarefas, código e testes sob supervisão; nunca aprovam nem fazem merge (seção 6) |

### 3.3 Ritos

| Rito | Quando | Duração | Formato | Resultado |
|---|---|---|---|---|
| Planejamento da sprint | 1º dia da sprint | Até 45 min | Chamada de vídeo | Histórias da release corrente escolhidas para a sprint, cada uma com um responsável atribuído no cartão do Trello |
| Sincronização | 2 vezes por semana | Assíncrona | Mensagem no grupo: o que fiz, o que vou fazer, o que está me bloqueando | Bloqueios visíveis cedo; o facilitador puxa conversa quando alguém está travado |
| Revisão de spec | Sob demanda, antes de implementar | — | PR da proposta OpenSpec (seção 5, passo 2) | Spec aprovada por outro integrante |
| Revisão da sprint | Último dia da sprint | Até 30 min | Chamada de vídeo com demonstração do que entrou em `develop` | Histórias aceitas ou devolvidas; documentos dos pacotes 1 e 2 atualizados quando o código os afetou |
| Retrospectiva | Logo após a revisão da sprint | 15 min | O que funcionou, o que atrapalhou, o que mudar | Uma ação de melhoria para a próxima sprint, registrada no cartão do Trello que a implementa ou como ajuste neste documento |

O refinamento do backlog não é um rito separado: ele acontece no planejamento, quando as histórias escolhidas são conferidas contra a definição de preparado.

### 3.4 Definição de preparado e definição de pronto

Uma história está **preparada** para entrar na sprint quando:

- tem descrição, critérios de aceitação, prioridade, estimativa e release no cartão do Trello;
- não depende de outra história que ainda não foi concluída;
- para histórias de código, o módulo afetado está identificado (seção 4.1).

Uma história está **pronta** quando:

- todos os critérios de aceitação do cartão são atendidos e o checklist `Tasks` está completo;
- o PR foi aprovado por outro integrante, o check `ci-ok` passou e o squash merge em `develop` foi feito, conforme o processo de GCS;
- para histórias de código, os cenários da spec viraram testes automatizados, a cobertura de domínio continua ≥ 70% e a mudança OpenSpec foi arquivada no mesmo PR do código (seção 5, passo 4);
- os documentos dos pacotes 1 e 2 afetados pela história foram atualizados no mesmo PR;
- o cartão do Trello registra os links dos PRs e está com a etiqueta **Concluída**.

### 3.5 Status no Trello

Cada lista do quadro é um épico, então o cartão não muda de lista. O status da história é marcado por etiqueta:

| Etiqueta | Quando aplicar |
|---|---|
| (sem etiqueta) | História ainda não iniciada |
| Em andamento | A branch da tarefa foi criada |
| Em revisão | O PR para `develop` foi aberto |
| Concluída | A história atende à definição de pronto |

## 4. OpenSpec

O OpenSpec é um framework leve de SDD que organiza as specs em Markdown dentro do repositório. O comando `openspec init` gera, para cada agente, os comandos de barra (`/opsx:*`) e as *skills* que conduzem o fluxo de proposta, implementação e arquivamento.

### 4.1 Estrutura no repositório

```
openspec/
├── config.yaml             # schema (spec-driven) e contexto do projeto lido pelos agentes
├── specs/                  # FONTE DE VERDADE: o que o sistema faz hoje
│   ├── iam/spec.md
│   ├── inventario/spec.md
│   ├── checkout/spec.md
│   ├── emissao/spec.md
│   └── telemetria/spec.md
└── changes/                # PROPOSTAS: o que vai mudar
    ├── <id-da-mudanca>/
    │   ├── proposal.md     # por quê e o quê (ligado à US-xx)
    │   ├── design.md       # decisões técnicas (opcional)
    │   ├── tasks.md        # checklist de implementação
    │   └── specs/<modulo>/spec.md   # deltas: ADDED / MODIFIED / REMOVED
    └── archive/            # mudanças concluídas
```

Cada módulo do enunciado (IAM, Inventário, Checkout, Emissão, Telemetria/DevOps) é uma *capability* com sua própria spec. As pastas de `specs/` são criadas à medida que as primeiras mudanças de cada módulo são arquivadas.

### 4.2 Formato de uma spec

Requisitos usam linguagem normativa (DEVE/SHALL) e cada um tem pelo menos um cenário no formato QUANDO/ENTÃO, que depois vira teste automatizado. Exemplo ilustrativo de delta numa proposta:

```markdown
## ADDED Requirements

### Requirement: Expiração de reserva temporária
O sistema DEVE liberar os assentos de uma reserva não paga após 10 minutos.

#### Scenario: Reserva expira sem pagamento
- **QUANDO** uma reserva permanece no estado Reservado por 10 minutos
- **ENTÃO** os assentos voltam ao inventário de forma atômica
- **E** um evento de expiração é publicado no Kafka
```

## 5. Workflow de uma história

```mermaid
flowchart LR
    A[US-xx no backlog] --> B[1. Proposta<br/>proposal + deltas + tasks]
    B --> C[2. Revisão da spec<br/>pelo grupo]
    C -->|ajustes| B
    C -->|aprovada| D[3. Implementação<br/>pelo agente]
    D --> F[4. Arquivamento na branch<br/>deltas → specs/]
    F --> E[5. Verificação<br/>testes + PR + CI + revisão]
    E -->|falhou| D
    E -->|aprovado| G([merge em develop])
```

Histórias só de documentação (como as do épico E0) não passam pelo OpenSpec: seguem direto o fluxo de branch, PR e revisão do processo de GCS.

### Passo 1 — Proposta (`/opsx:propose`)
- O desenvolvedor escolhe uma história da sprint (ex.: US-23, reserva de assentos), cria a branch da tarefa e pede ao agente uma proposta de mudança. Quando a ideia ainda está imatura, `/opsx:explore` ajuda a investigá-la antes.
- O agente lê o contexto em `openspec/config.yaml` e as specs existentes e gera `proposal.md`, `tasks.md`, `design.md` (quando há decisão técnica, como uso de lock distribuído no Redis) e os deltas de spec.
- `openspec validate <id> --strict` verifica o formato.

### Passo 2 — Revisão da spec
- A proposta é aberta como PR ou revisada pelo grupo antes de qualquer código.
- Critérios de aceite da história no backlog são conferidos contra os cenários da spec.
- Ajustes são feitos com `/opsx:update`, iterando com o agente até a aprovação.

### Passo 3 — Implementação (`/opsx:apply`)
- O agente implementa seguindo `tasks.md`, marcando cada tarefa concluída.
- Testes são escritos a partir dos cenários: unitários para máquinas de estado e regras de domínio, integração com Testcontainers (PostgreSQL, Kafka, Redis).
- O desenvolvedor acompanha, revisa o diff e corrige o rumo quando necessário.

### Passo 4 — Arquivamento (`/opsx:archive`)
- Com as tarefas concluídas, ainda na branch da história e antes de pedir a revisão, o arquivamento aplica os deltas em `openspec/specs/` e move a mudança para `changes/archive/`. Para atualizar as specs principais sem arquivar, existe `/opsx:sync`.
- O arquivamento entra no mesmo PR do código, de modo que o merge leva código, testes e specs consolidadas juntos, sem um PR separado só para arquivar. Se a revisão pedir mudança de comportamento, as specs em `openspec/specs/` e a mudança arquivada são ajustadas na mesma branch.
- As specs passam a descrever o comportamento atual do sistema e servem de base para as próximas propostas.

### Passo 5 — Verificação
- PR para `develop`; o GitHub Actions executa a pipeline descrita em [`pipeline-desenvolvimento.md`](pipeline-desenvolvimento.md) (lint, compilação, testes e cobertura ≥ 70% de domínio).
- Revisão de código e das specs consolidadas por outro integrante (o agente também pode ser usado para revisão).

## 6. Ferramentas e agentes

### Claude Code
Agente de linha de comando da Anthropic, executado no terminal dentro do repositório.
- **Uso principal**: criação e refinamento de propostas OpenSpec, implementação dos microsserviços backend, testes e configuração de infraestrutura (Docker Compose, Kafka, pipelines do GitHub Actions).
- **Integração**: comandos em `.claude/commands/opsx/` e skills em `.claude/skills/`, gerados pelo `openspec init`.

### Google Antigravity
IDE agêntica do Google, com agentes que planejam, editam código e validam no navegador integrado, gerando artefatos (planos de implementação, listas de tarefas, walkthroughs) para revisão.
- **Uso principal**: implementação da SPA (front-end), validação visual dos fluxos no navegador e tarefas que se beneficiam de execução paralela de agentes.
- **Integração**: workflows em `.agents/workflows/` e skills em `.agents/skills/`, que leem as mesmas specs e aplicam as mudanças a partir de `tasks.md`.

### Outros agentes
O `openspec init` também gerou as mesmas integrações para o Gemini CLI (`.gemini/`) e o GitHub Copilot (`.github/prompts/` e `.github/skills/`). Elas ficam disponíveis para quem preferir essas ferramentas; o fluxo e as specs são os mesmos.

### Divisão de responsabilidades

| Atividade | Responsável |
|---|---|
| Escolher a história e aprovar a spec | Grupo (humano) |
| Gerar proposta, deltas e tarefas | Claude Code |
| Implementar backend, mensageria e infraestrutura | Claude Code |
| Implementar e validar front-end (SPA) | Antigravity |
| Revisar diff, aprovar PR e fazer merge | Grupo (humano) |
| Rodar lint, testes e cobertura | GitHub Actions |

Os agentes nunca aprovam PRs nem fazem merge em `develop`: a decisão final é sempre de um integrante do grupo.

## 7. Specs utilizadas

- **`openspec/config.yaml`**: define o schema `spec-driven` e, no campo `context`, o contexto compartilhado com os agentes (domínio de bilhetagem, stack, arquitetura de microsserviços, Keycloak, Kafka, padrões como Transactional Outbox e Idempotency-Key, convenções de código e testes). O campo foi preenchido na US-11, a primeira mudança de código. Como o `openspec validate --strict` só reconhece as palavras normativas em inglês, cada requisito escreve "DEVE (MUST)" na primeira ocorrência.
- **Comandos e skills `opsx`**: instruções que todo agente segue em cada passo (propor, atualizar, aplicar, sincronizar, arquivar), uma cópia por agente nas pastas da seção 6.
- **`openspec/specs/<modulo>/spec.md`**: uma spec por módulo do enunciado.
- **`openspec/changes/<id>/`**: uma mudança por história (ou parte de história) do backlog, nomeada com o identificador da história para manter a rastreabilidade (ex.: `us-23-reserva-assentos`).

## 8. Exemplo real de spec e resultado

A primeira mudança concluída de ponta a ponta foi a da US-11 (esqueleto dos serviços, gateway e SPA), feita com o Claude Code.

| Passo | Artefato |
|---|---|
| 1. Proposta | [`proposal.md`](../openspec/changes/archive/2026-11-26-us-11-esqueleto-servicos-gateway-spa/proposal.md), [`design.md`](../openspec/changes/archive/2026-11-26-us-11-esqueleto-servicos-gateway-spa/design.md) (decisões D1 a D12) e [`tasks.md`](../openspec/changes/archive/2026-11-26-us-11-esqueleto-servicos-gateway-spa/tasks.md) (24 tarefas) |
| 1. Deltas de spec | [`servico-base`](../openspec/changes/archive/2026-11-26-us-11-esqueleto-servicos-gateway-spa/specs/servico-base/spec.md), [`api-gateway`](../openspec/changes/archive/2026-11-26-us-11-esqueleto-servicos-gateway-spa/specs/api-gateway/spec.md) e [`spa-base`](../openspec/changes/archive/2026-11-26-us-11-esqueleto-servicos-gateway-spa/specs/spa-base/spec.md) |
| 3 e 5. Código, testes e revisão | [PR #9](https://github.com/arturkcorr3a/EventFlow/pull/9) |
| 4. Specs consolidadas | [`openspec/specs/servico-base`](../openspec/specs/servico-base/spec.md), [`openspec/specs/api-gateway`](../openspec/specs/api-gateway/spec.md) e [`openspec/specs/spa-base`](../openspec/specs/spa-base/spec.md) |

Um requisito da spec `api-gateway` e o teste que verifica um dos seus cenários:

```markdown
### Requirement: Roteamento HTTP por prefixo
O gateway DEVE (MUST) encaminhar toda requisição cujo caminho comece com `/api/iam/`, [...]
preservando método, caminho, query string, cabeçalhos e corpo [...]

#### Scenario: Cabeçalhos de autenticação e idempotência preservados
- **QUANDO** a SPA faz `POST /api/checkout/pedidos` com os cabeçalhos `Authorization` e `Idempotency-Key` e um corpo JSON
- **ENTÃO** o Checkout recebe os dois cabeçalhos e o corpo sem alteração
```

```java
// services/gateway/src/test/java/br/pucrs/eventflow/gateway/RoutingTest.java
@Test
void authorizationIdempotencyHeadersAndBodyArePreserved() throws Exception {
  WireMockServer checkout = SERVICES.get("checkout");
  checkout.stubFor(post(urlEqualTo("/api/checkout/pedidos")).willReturn(aResponse()));
  String body = "{\"reservaId\":\"r-1\"}";

  send(
      request("/api/checkout/pedidos")
          .header("Authorization", "Bearer test-token")
          .header("Idempotency-Key", "key-123")
          .header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(body)));

  checkout.verify(
      postRequestedFor(urlEqualTo("/api/checkout/pedidos"))
          .withHeader("Authorization", equalTo("Bearer test-token"))
          .withHeader("Idempotency-Key", equalTo("key-123"))
          .withRequestBody(equalToJson(body)));
}
```

Lições da primeira mudança:

- A implementação revelou um ponto que o design não previa: o Spring Boot não falha com variável de ambiente ausente. A decisão D5 foi atualizada no próprio `design.md` antes do arquivamento, mantendo spec, design e código coerentes.
- A revisão do grupo aconteceu no PR do código, e não antes dele, como prevê o passo 2. Nas próximas histórias, a proposta deve ser revisada antes da implementação.
- O arquivamento foi feito depois do merge, num PR separado (#10). A partir daí, o passo 4 passou a arquivar na branch da história, no mesmo PR do código.
