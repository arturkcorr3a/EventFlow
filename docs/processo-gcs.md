# Processo de Gerenciamento da Configuração de Software — EventFlow

## 1. Objetivo e escopo

Este documento define o processo de Gerenciamento da Configuração de Software (GCS) do EventFlow e compõe o Pacote 2 — Arquitetura e Infraestrutura de Desenvolvimento. O processo estabelece como identificar, versionar, revisar, integrar e disponibilizar alterações, mantendo a rastreabilidade entre as histórias do backlog e os artefatos do projeto.

As regras descritas representam o processo definido pelo grupo. A configuração de proteções de branches e da integração contínua no GitHub deve materializar essas regras; este documento não afirma que essas configurações já estejam ativas.

## 2. Ferramentas e itens de configuração

| Ferramenta | Finalidade |
|---|---|
| Git | Controle de versões, histórico de alterações, branches e tags. |
| GitHub | Hospedagem do repositório, Pull Requests (PRs), revisão e integração das alterações. |
| Trello | Organização do backlog, identificação das histórias de usuário e acompanhamento das tarefas. |
| GitHub Actions | Ferramenta prevista para executar as verificações automatizadas da pipeline. |
| OpenSpec | Organização das especificações e propostas de mudanças utilizadas no desenvolvimento orientado a especificações. |

O repositório do projeto é https://github.com/arturkcorr3a/EventFlow. O backlog é mantido no Trello, referenciado no README do projeto.

São itens de configuração: código-fonte dos serviços e do frontend, testes, documentação, diagramas e seus arquivos-fonte, especificações OpenSpec, contratos de APIs e eventos, migrações de banco, manifestos e arquivos de dependências, arquivos de construção, configurações de infraestrutura e definição da pipeline.

Credenciais, tokens, chaves privadas, arquivos com segredos e dados pessoais reais não devem ser versionados. Configurações de exemplo devem utilizar valores fictícios e indicar as variáveis necessárias. Dependências instaladas, arquivos temporários e resultados gerados pelo build devem ser excluídos pelo `.gitignore`, salvo quando constituírem um artefato de entrega deliberadamente versionado.

## 3. Estratégia de branches

| Branch | Responsabilidade |
|---|---|
| `main` | Manter as versões consolidadas para entrega. Recebe a integração de `develop` por PR. |
| `develop` | Integrar as tarefas revisadas e servir de base para o desenvolvimento. |
| Branch de tarefa | Isolar as alterações de uma tarefa vinculada a uma história do Trello. É criada a partir de `develop`. |

Cada tarefa deve possuir sua própria branch antes de qualquer alteração. Antes de iniciar uma tarefa, o integrante verifica a branch atual e o estado da cópia local, preservando alterações existentes e evitando misturar trabalhos distintos.

A nomenclatura das branches de tarefa segue o formato `tipo/US-nn-descricao`. O identificador `US-nn` deve corresponder à história no Trello; a descrição deve ser curta, sem espaços ou acentos e com palavras separadas por hífen.

| Tipo | Uso | Exemplo ilustrativo |
|---|---|---|
| `feat` | Nova funcionalidade | `feat/US-23-reserva-assentos` |
| `fix` | Correção de comportamento | `fix/US-24-expiracao-reserva` |
| `docs` | Documentação | `docs/US-07-processo-gcs` |
| `test` | Criação ou melhoria de testes | `test/US-47-integracao-reservas` |
| `refactor` | Reorganização de código sem alteração do comportamento esperado | `refactor/US-27-estados-pedido` |
| `chore` | Configuração e manutenção técnica | `chore/US-10-pipeline-ci` |

Os exemplos ilustram a convenção e não representam branches já criadas. Quando houver mais de uma tarefa para a mesma história, as descrições devem distingui-las. O cartão do Trello deve registrar os links das branches ou dos PRs correspondentes.

## 4. Convenção de commits

As mensagens de commit devem ser objetivas e seguir o formato `tipo: descricao`, utilizando os tipos definidos para as branches. Um escopo pode ser acrescentado quando ajudar a identificar o módulo, como em `feat(inventario): adicionar reserva atomica`.

Cada commit deve representar uma alteração coerente. Mudanças sem relação com a tarefa devem ser realizadas em outra branch. Mensagens genéricas, como “ajustes” ou “atualizações”, devem ser evitadas.

O commit resultante do squash deve incluir o identificador da história. Exemplo: `docs: US-07 documentar processo de GCS`. Assim, a relação com o Trello permanece identificável mesmo após a exclusão da branch.

## 5. Fluxo de alteração e rastreabilidade

1. **Selecionar a tarefa:** o integrante escolhe uma história no Trello, verifica seus critérios de aceite e registra a responsabilidade pela tarefa.
2. **Preparar a branch:** verifica o estado do repositório, atualiza `develop` e cria uma branch exclusiva seguindo a convenção definida.
3. **Especificar e executar:** para funcionalidades, segue o processo de especificação e revisão descrito no documento de desenvolvimento suportado por IA. Realiza as alterações e mantém documentação, contratos e testes pertinentes atualizados.
4. **Validar:** executa as verificações adequadas ao tipo de alteração. Para documentação, verifica clareza, consistência e links; para código, executa os testes e demais verificações aplicáveis.
5. **Abrir o PR:** publica a branch e abre um PR para `develop`, informando a história e o link do cartão no Trello, o objetivo, as alterações, a validação realizada e eventuais limitações.
6. **Revisar:** outro integrante avalia o PR e solicita ajustes quando necessário. O autor responde aos comentários e realiza as correções.
7. **Integrar:** após a aprovação e as verificações exigidas, qualquer integrante pode realizar o squash merge para `develop`.
8. **Encerrar:** atualiza o cartão do Trello, registra o PR integrado e exclui a branch de tarefa quando ela não for mais necessária.

A rastreabilidade deve permitir percorrer: história no Trello → branch → PR → commit integrado → especificações, código, testes e documentação afetados.

## 6. Revisão e aprovação de Pull Requests

Todo PR deve receber a aprovação de pelo menos um integrante diferente do autor. A revisão deve considerar aderência à história, correção, legibilidade, impacto nas integrações, testes e atualização dos documentos relacionados.

Antes do merge, os conflitos devem estar resolvidos e os apontamentos que impedem a aprovação devem estar atendidos. Alterações relevantes realizadas após a aprovação devem ser submetidas novamente ao revisor antes da integração.

Qualquer integrante pode realizar o merge após a aprovação. O autor pode integrar o próprio PR, desde que a aprovação tenha sido concedida por outro integrante e as verificações exigidas tenham sido satisfeitas. Agentes de IA podem auxiliar na elaboração e na revisão, mas não substituem a aprovação humana.

As branches `main` e `develop` devem ser protegidas para exigir PRs e pelo menos uma aprovação de outro integrante, impedir pushes diretos e impedir reescrita de histórico por force push. Quando a pipeline estiver configurada, suas verificações aplicáveis devem ser exigidas para integração. Enquanto a proteção automática não estiver ativa, o grupo deve cumprir essas regras pelo procedimento de revisão e registrar a limitação.

## 7. Estratégia de merge

### 7.1 Branch de tarefa para `develop`

Os PRs de tarefa devem utilizar **squash merge**. Os commits da branch são consolidados em um único commit na `develop`, mantendo uma unidade de histórico por tarefa integrada. O título do PR deve ser apropriado para a mensagem desse commit, contendo o tipo, o identificador da história e uma descrição objetiva.

### 7.2 `develop` para `main`

A consolidação de uma entrega deve ocorrer por PR de `develop` para `main`, utilizando **merge commit**. Essa estratégia preserva os commits integrados em `develop` e registra explicitamente o ponto de consolidação da entrega em `main`.

O PR de entrega também exige aprovação de outro integrante e deve descrever o conteúdo incluído e a validação realizada. Após o merge, o histórico de `main` deve ser incorporado novamente em `develop` por PR com merge commit quando necessário, mantendo as branches alinhadas e sem reescrever o histórico.

As configurações do repositório devem permitir as duas estratégias. O responsável pelo merge deve selecionar a estratégia correspondente ao destino do PR.

## 8. Integração contínua e critérios de integração

A pipeline prevista no GitHub Actions deve executar verificações em PRs para `develop` e `main` e nas integrações em `develop`. As etapas incluem lint, testes automatizados e compilação dos componentes aplicáveis. O detalhamento das etapas e de suas dependências pertence ao documento de descrição esquemática da pipeline.

Para código de domínio, a estratégia de testes do projeto prevê cobertura mínima de 70%, conforme o enunciado. Testes de integração devem utilizar Testcontainers com PostgreSQL e Kafka, incluindo Redis quando aplicável. Esses controles serão incorporados à pipeline conforme os componentes forem implementados.

Uma verificação obrigatória com falha impede o merge. Uma etapa ainda não implementada não deve ser apresentada como executada ou aprovada; sua ausência deve ser registrada no PR. Alterações exclusivamente documentais devem receber a validação pertinente, sem exigir testes de componentes que não foram afetados.

## 9. Identificação e controle das entregas

Cada entrega deve ser identificada por uma tag anotada no commit correspondente de `main`. Para os pacotes acadêmicos, adota-se a convenção `pacote-N-vM`, em que N identifica o pacote e M identifica a revisão entregue. Por exemplo, `pacote-2-v1` identifica a primeira versão do Pacote 2 e `pacote-2-v2` identifica uma revisão posterior.

A tag registra uma baseline: o conjunto exato de artefatos consolidado para a entrega. Tags já publicadas não devem ser movidas para outro commit. Uma correção exige nova revisão e nova tag.

O registro da entrega no GitHub deve informar a tag, o resumo do conteúdo, os documentos incluídos e as limitações conhecidas. O integrante que realizar a consolidação deve verificar se o conteúdo do repositório corresponde ao material entregue.

## 10. Controle de mudanças e recuperação

Mudanças em requisitos, arquitetura, modelo de dados e contratos de mensageria seguem o mesmo fluxo de branch, PR e revisão. Devem atualizar os documentos e as especificações afetados, preservando a coerência entre o comportamento previsto e os artefatos versionados.

Conflitos devem ser resolvidos na branch de origem, com nova validação das partes afetadas. Se uma alteração integrada precisar ser desfeita, deve ser criado um PR de reversão, preservando o histórico. A correção definitiva deve seguir uma nova branch de tarefa vinculada à história correspondente.

## 11. Responsabilidades

| Papel na tarefa | Responsabilidades |
|---|---|
| Autor | Preservar o trabalho existente, criar a branch, executar e validar a alteração, abrir o PR e manter a rastreabilidade no Trello. |
| Revisor | Avaliar o conteúdo, registrar problemas e aprovar quando os critérios forem atendidos. Deve ser diferente do autor. |
| Integrante que realiza o merge | Conferir aprovação, verificações e estratégia de merge antes de integrar. |
| Grupo | Manter as convenções, configurar os controles do GitHub e revisar o processo quando necessário. |
| Responsável pela consolidação da entrega | Abrir ou acompanhar o PR para `main`, conferir os artefatos e registrar a versão por tag. Pode ser qualquer integrante designado para aquela entrega. |

## 12. Relação com os demais documentos

Este processo complementa o documento `docs/processo-desenvolvimento-ia.md`, que descreve o ciclo de desenvolvimento suportado por IA e especificações. A descrição esquemática da pipeline detalha a automação das verificações aqui previstas. A arquitetura C4, o modelo conceitual e a estrutura Kafka são itens de configuração submetidos às mesmas regras de controle e revisão.

<!-- PR de teste da US-10, não integrar -->
