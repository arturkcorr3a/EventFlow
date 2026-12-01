## MODIFIED Requirements

### Requirement: Layout comum
A SPA DEVE (MUST) renderizar todas as páginas dentro de um layout comum com cabeçalho contendo o nome EventFlow e links de navegação para as rotas iniciais. O último link do cabeçalho é "Entrar" (para `/login`) quando não há usuário autenticado e o nome do usuário (para `/perfil`) quando há, seguido do botão "Sair". A troca de página por esses links NÃO DEVE recarregar o documento.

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
- **E** não exibe o botão "Sair"

#### Scenario: Cabeçalho com usuário autenticado
- **QUANDO** a usuária "Ana Souza" está autenticada na aba
- **ENTÃO** o cabeçalho exibe o link "Ana Souza" apontando para `/perfil` no lugar do link "Entrar"
- **E** exibe o botão "Sair"
