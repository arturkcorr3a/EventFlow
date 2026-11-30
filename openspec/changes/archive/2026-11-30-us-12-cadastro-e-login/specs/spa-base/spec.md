# Spec Delta

## MODIFIED Requirements

### Requirement: Rotas iniciais
A SPA DEVE (MUST) oferecer as rotas `/` (catálogo), `/eventos/:eventoId`, `/login`, `/auth/callback`, `/perfil`, `/meus-ingressos`, `/organizador`, `/operador` e `/admin`, cada uma exibindo uma página identificada pelo seu título. As páginas podem ser provisórias até a história que as implementa.

#### Scenario: Acesso direto a uma rota
- **QUANDO** o usuário abre `/meus-ingressos` diretamente na barra de endereço
- **ENTÃO** a SPA exibe a página "Meus ingressos"

#### Scenario: Rota com parâmetro
- **QUANDO** o usuário abre `/eventos/42`
- **ENTÃO** a SPA exibe a página do evento com acesso ao identificador `42`

#### Scenario: Rota de perfil
- **QUANDO** o usuário abre `/perfil` diretamente na barra de endereço
- **ENTÃO** a SPA exibe a página "Meu perfil"

### Requirement: Layout comum
A SPA DEVE (MUST) renderizar todas as páginas dentro de um layout comum com cabeçalho contendo o nome EventFlow e links de navegação para as rotas iniciais. O último link do cabeçalho é "Entrar" (para `/login`) quando não há usuário autenticado e o nome do usuário (para `/perfil`) quando há. A troca de página por esses links NÃO DEVE recarregar o documento.

#### Scenario: Layout presente em todas as páginas
- **QUANDO** o usuário abre qualquer rota da SPA
- **ENTÃO** o cabeçalho com o nome EventFlow e os links de navegação é exibido

#### Scenario: Navegação sem recarregar
- **QUANDO** o usuário clica no link "Meus ingressos" do cabeçalho estando no catálogo
- **ENTÃO** a SPA exibe a página "Meus ingressos" e o endereço muda para `/meus-ingressos`
- **E** o documento não é recarregado

#### Scenario: Cabeçalho sem usuário autenticado
- **QUANDO** não há usuário autenticado na aba
- **ENTÃO** o cabeçalho exibe o link "Entrar" apontando para `/login`

#### Scenario: Cabeçalho com usuário autenticado
- **QUANDO** a usuária "Ana Souza" está autenticada na aba
- **ENTÃO** o cabeçalho exibe o link "Ana Souza" apontando para `/perfil` no lugar do link "Entrar"

## ADDED Requirements

### Requirement: Página de perfil
A página `/perfil` DEVE (MUST) buscar o perfil em `GET /api/iam/me`, enviando o access token no cabeçalho `Authorization`, e exibir nome, e-mail, papéis e data de criação da conta. Sem usuário autenticado, a página não chama a API e oferece o login. Se a chamada falhar, a página exibe uma mensagem de erro.

#### Scenario: Usuário autenticado abre o perfil
- **QUANDO** um usuário autenticado abre `/perfil`
- **ENTÃO** a SPA chama `GET /api/iam/me` com `Authorization: Bearer <access token>`
- **E** exibe o nome, o e-mail, os papéis e a data de criação devolvidos

#### Scenario: Perfil sem usuário autenticado
- **QUANDO** um usuário não autenticado abre `/perfil`
- **ENTÃO** a SPA não chama a API
- **E** exibe um convite para entrar com o botão "Entrar"

#### Scenario: Falha ao buscar o perfil
- **QUANDO** um usuário autenticado abre `/perfil` e a chamada a `GET /api/iam/me` falha
- **ENTÃO** a página exibe "Não foi possível carregar o perfil."
