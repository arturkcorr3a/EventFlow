# Spec Delta

## MODIFIED Requirements

### Requirement: Layout comum
A SPA DEVE (MUST) renderizar todas as páginas dentro de um layout comum com cabeçalho contendo o nome EventFlow e links de navegação. Os links "Catálogo" e "Meus ingressos" aparecem sempre; "Organizador" e "Meus eventos" só para quem tem o papel `ORGANIZADOR`, "Operador" só para `OPERADOR` e "Administração" só para `ADMIN`. O último link do cabeçalho é "Entrar" (para `/login`) quando não há usuário autenticado e o nome do usuário (para `/perfil`) quando há, seguido do botão "Sair". A troca de página por esses links NÃO DEVE recarregar o documento.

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
- **E** não exibe os links "Organizador", "Meus eventos", "Operador" nem "Administração"

#### Scenario: Cabeçalho com usuário autenticado
- **QUANDO** a usuária "Ana Souza" está autenticada na aba
- **ENTÃO** o cabeçalho exibe o link "Ana Souza" apontando para `/perfil` no lugar do link "Entrar"
- **E** exibe o botão "Sair"

#### Scenario: Menu de um Cliente
- **QUANDO** está autenticado um usuário só com o papel `CLIENTE`
- **ENTÃO** o cabeçalho exibe "Catálogo" e "Meus ingressos"
- **E** não exibe "Organizador", "Meus eventos", "Operador" nem "Administração"

#### Scenario: Menu por papel
- **QUANDO** está autenticado um usuário com os papéis `CLIENTE` e `ORGANIZADOR`
- **ENTÃO** o cabeçalho exibe "Organizador" e "Meus eventos"
- **E** não exibe "Operador" nem "Administração"

#### Scenario: Menu de quem tem todos os papéis
- **QUANDO** está autenticado um usuário com `CLIENTE`, `ORGANIZADOR`, `OPERADOR` e `ADMIN`
- **ENTÃO** o cabeçalho exibe, nesta ordem, "Catálogo", "Meus ingressos", "Organizador", "Operador", "Administração" e "Meus eventos"
