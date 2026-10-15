# Processo de Desenvolvimento Suportado por IA — EventFlow

> Atende ao item do enunciado "Documentação do Processo de Desenvolvimento de Software utilizado": suportado por IA, com ciclo de desenvolvimento, ferramentas, agentes e specs utilizadas.

## 1. Visão geral

O EventFlow é desenvolvido com **SDD (Spec-Driven Development)**: nenhuma funcionalidade é implementada sem antes existir uma especificação escrita, revisada e aprovada pelo grupo. As specs ficam versionadas no repositório e são a fonte de verdade tanto para os desenvolvedores quanto para os agentes de IA.

| Item | Escolha |
|---|---|
| Metodologia | SDD (Spec-Driven Development) |
| Framework de specs | [OpenSpec](https://github.com/Fission-AI/OpenSpec) |
| Agentes de IA | Claude Code (terminal) e Google Antigravity (IDE agêntica) |
| Origem do trabalho | Backlog em Story Mapping (épicos E*, histórias US-xx, releases R0–R2) |
| Versionamento e CI | Git + GitHub Actions (PR/merge para `develop`) |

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

## 3. OpenSpec

O OpenSpec é um framework leve de SDD que organiza as specs em Markdown dentro do repositório e integra-se aos agentes por meio de comandos e de um arquivo de instruções (`AGENTS.md`).

### 3.1 Estrutura no repositório

```
openspec/
├── project.md              # contexto do projeto: stack, convenções, arquitetura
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

Cada módulo do enunciado (IAM, Inventário, Checkout, Emissão, Telemetria/DevOps) é uma *capability* com sua própria spec.

### 3.2 Formato de uma spec

Requisitos usam linguagem normativa (DEVE/SHALL) e cada um tem pelo menos um cenário no formato QUANDO/ENTÃO, que depois vira teste automatizado. Exemplo de delta numa proposta:

```markdown
## ADDED Requirements

### Requirement: Expiração de reserva temporária
O sistema DEVE liberar os assentos de uma reserva não paga após 10 minutos.

#### Scenario: Reserva expira sem pagamento
- **QUANDO** uma reserva permanece no estado Reservado por 10 minutos
- **ENTÃO** os assentos voltam ao inventário de forma atômica
- **E** um evento de expiração é publicado no Kafka
```

## 4. Workflow proposto

```mermaid
flowchart LR
    A[US-xx no backlog] --> B[1. Proposta<br/>proposal + deltas + tasks]
    B --> C[2. Revisão da spec<br/>pelo grupo]
    C -->|ajustes| B
    C -->|aprovada| D[3. Implementação<br/>pelo agente]
    D --> E[4. Verificação<br/>testes + PR + CI]
    E -->|falhou| D
    E -->|merge em develop| F[5. Arquivamento<br/>deltas → specs/]
```

### Passo 1 — Proposta (`/openspec:proposal`)
- O desenvolvedor escolhe uma história da release corrente (ex.: US-xx de reserva de assentos) e pede ao agente uma proposta de mudança.
- O agente lê `project.md` e as specs existentes e gera `proposal.md`, `tasks.md`, `design.md` (quando há decisão técnica, como uso de lock distribuído no Redis) e os deltas de spec.
- `openspec validate <id> --strict` verifica o formato.

### Passo 2 — Revisão da spec
- A proposta é aberta como PR ou revisada pelo grupo antes de qualquer código.
- Critérios de aceite da história no backlog são conferidos contra os cenários da spec.
- Ajustes são feitos iterando com o agente até a aprovação.

### Passo 3 — Implementação (`/openspec:apply`)
- O agente implementa seguindo `tasks.md`, marcando cada tarefa concluída.
- Testes são escritos a partir dos cenários: unitários para máquinas de estado e regras de domínio, integração com Testcontainers (PostgreSQL, Kafka, Redis).
- O desenvolvedor acompanha, revisa o diff e corrige o rumo quando necessário.

### Passo 4 — Verificação
- PR para `develop`; o GitHub Actions roda build, testes e cobertura (meta ≥ 70% de domínio).
- Revisão de código por outro integrante (o agente também pode ser usado para revisão).

### Passo 5 — Arquivamento (`/openspec:archive`)
- Após o merge, `openspec archive <id>` aplica os deltas em `openspec/specs/` e move a mudança para `changes/archive/`.
- As specs passam a descrever o comportamento atual do sistema e servem de base para as próximas propostas.

> Os nomes dos comandos podem variar com a versão do OpenSpec (ex.: `/opsx:propose`, `/opsx:apply`, `/opsx:archive` nas versões mais novas). O fluxo é o mesmo.

## 5. Ferramentas e agentes

### Claude Code
Agente de linha de comando da Anthropic, executado no terminal dentro do repositório.
- **Uso principal**: criação e refinamento de propostas OpenSpec, implementação dos microsserviços backend, testes e configuração de infraestrutura (Docker Compose, Kafka, pipelines do GitHub Actions).
- **Integração**: `openspec init` registra os comandos de barra (`/openspec:*`) e o `CLAUDE.md` aponta para `AGENTS.md`.

### Google Antigravity
IDE agêntica do Google, com agentes que planejam, editam código e validam no navegador integrado, gerando artefatos (planos de implementação, listas de tarefas, walkthroughs) para revisão.
- **Uso principal**: implementação da SPA (front-end), validação visual dos fluxos no navegador e tarefas que se beneficiam de execução paralela de agentes.
- **Integração**: lê as mesmas specs e o mesmo `AGENTS.md`, aplicando as mudanças a partir de `tasks.md`.

### Divisão de responsabilidades

| Atividade | Responsável |
|---|---|
| Escolher a história e aprovar a spec | Grupo (humano) |
| Gerar proposta, deltas e tarefas | Claude Code |
| Implementar backend, mensageria e infraestrutura | Claude Code |
| Implementar e validar front-end (SPA) | Antigravity |
| Revisar diff, aprovar PR e fazer merge | Grupo (humano) |
| Rodar testes e cobertura | GitHub Actions |

Os agentes nunca fazem merge em `develop`: a decisão final é sempre de um integrante do grupo.

## 6. Specs utilizadas

- **`openspec/project.md`**: contexto compartilhado com os agentes (domínio de bilhetagem, stack, arquitetura de microsserviços, Keycloak, Kafka, padrões como Transactional Outbox e Idempotency-Key, convenções de código e testes).
- **`AGENTS.md`**: instruções que todo agente segue (sempre trabalhar a partir de uma proposta aprovada, rodar testes antes de concluir, não alterar specs fora de uma mudança).
- **`openspec/specs/<modulo>/spec.md`**: uma spec por módulo do enunciado.
- **`openspec/changes/<id>/`**: uma mudança por história (ou parte de história) do backlog, nomeada com o identificador da história para manter a rastreabilidade (ex.: `us-xx-reserva-assentos`).
