# spa-organizador-eventos Specification

## Purpose

Define as telas com que o Organizador lista, cria, edita, publica e cancela seus eventos na SPA.

## Requirements

### Requirement: Rotas do Organizador
A SPA DEVE (MUST) ter as rotas `/organizador/eventos` (lista), `/organizador/eventos/novo` (formulário de criação) e `/organizador/eventos/:eventoId` (formulário de edição e ações do evento), dentro do layout comum. Sem sessão, cada uma DEVE (MUST) mostrar o convite para entrar, sem chamar a API. As rotas existentes `/organizador` e as demais não mudam.

#### Scenario: Sem sessão
- **QUANDO** um visitante sem sessão abre `/organizador/eventos`
- **ENTÃO** a SPA mostra o convite com "Entrar" e não faz chamada à API

#### Scenario: Rota existente preservada
- **QUANDO** o usuário abre `/organizador`
- **ENTÃO** a página provisória continua aparecendo

### Requirement: Lista de eventos do Organizador
A página `/organizador/eventos` DEVE (MUST) listar, paginados, os eventos do usuário autenticado, mostrando nome, data e hora, local, estado e um link para abrir cada um, e um botão "Novo evento". Sem eventos, DEVE (MUST) mostrar uma mensagem de lista vazia com o mesmo botão. Em falha da API, DEVE (MUST) mostrar "Não foi possível carregar os eventos.", e em `403`, "Você não tem permissão de Organizador."

#### Scenario: Lista com eventos
- **QUANDO** a API devolve dois eventos
- **ENTÃO** a página mostra os dois, cada um com seu estado

#### Scenario: Lista vazia
- **QUANDO** a API devolve nenhum evento
- **ENTÃO** a página mostra a mensagem de lista vazia e o botão "Novo evento"

#### Scenario: Usuário sem o papel
- **QUANDO** a API responde `403`
- **ENTÃO** a página mostra "Você não tem permissão de Organizador."

### Requirement: Formulário do evento
A SPA DEVE (MUST) oferecer um formulário com os campos do evento (nome, descrição, categoria, data e hora, local, cidade, abertura das vendas) e o envio da imagem, que cria o evento em rascunho ou, na rota de edição, altera um rascunho. Os erros `400` da API DEVEM (MUST) aparecer junto dos campos citados. Em evento que não está em `RASCUNHO`, o formulário DEVE (MUST) aparecer somente leitura.

#### Scenario: Criar evento
- **QUANDO** o Organizador preenche o formulário e confirma
- **ENTÃO** a SPA envia `POST /api/inventario/organizador/eventos` com `Authorization: Bearer` e abre a edição do evento criado

#### Scenario: Erro de validação
- **QUANDO** a API responde `400` citando `nome`
- **ENTÃO** a mensagem aparece junto do campo nome e o formulário mantém o que foi digitado

#### Scenario: Evento publicado em somente leitura
- **QUANDO** o Organizador abre um evento `PUBLICADO`
- **ENTÃO** os campos aparecem desabilitados e não há botão de salvar

### Requirement: Publicar e cancelar pela SPA
A página do evento DEVE (MUST) oferecer "Publicar" (em `RASCUNHO`), "Encerrar" (em `PUBLICADO`) e "Cancelar evento" (em `RASCUNHO` e `PUBLICADO`), pedindo confirmação antes de cancelar. Quando a API recusar a publicação com `422`, DEVE (MUST) listar as condições não atendidas devolvidas por ela, e o estado mostrado só muda depois da resposta de sucesso.

#### Scenario: Publicação recusada
- **QUANDO** a API responde `422` com "sem mapa" e "sem lote"
- **ENTÃO** a página lista as duas pendências e o estado continua "Rascunho"

#### Scenario: Cancelamento pede confirmação
- **QUANDO** o Organizador aciona "Cancelar evento" e não confirma
- **ENTÃO** nenhuma chamada é feita à API
