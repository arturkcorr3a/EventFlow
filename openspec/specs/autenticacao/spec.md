# autenticacao Specification

## Purpose
Define como uma pessoa obtém identidade no EventFlow: autocadastro com o papel Cliente e login no provedor de identidade (Keycloak) por OpenID Connect com PKCE, com a sessão resultante mantida pela SPA.

## Requirements

### Requirement: Autocadastro com papel Cliente
A plataforma DEVE (MUST) permitir que uma pessoa sem conta crie a própria conta informando nome, e-mail e senha na página de cadastro do provedor de identidade, aberta a partir da SPA. A conta criada DEVE receber o papel `CLIENTE` e nenhum outro papel da plataforma, e a pessoa volta à SPA já autenticada.

#### Scenario: Cadastro de um novo cliente
- **QUANDO** uma pessoa escolhe "Criar conta" na página `/login` e preenche nome, e-mail ainda não cadastrado e senha no formulário do provedor de identidade
- **ENTÃO** o provedor de identidade passa a ter um usuário com esse e-mail e o papel `CLIENTE`
- **E** a pessoa volta à SPA autenticada, com o nome exibido no cabeçalho

#### Scenario: Nenhum papel além de Cliente
- **QUANDO** uma conta é criada pelo autocadastro
- **ENTÃO** o access token emitido para ela contém o papel `CLIENTE`
- **E** não contém os papéis `ORGANIZADOR`, `OPERADOR` nem `ADMIN`

#### Scenario: E-mail já cadastrado
- **QUANDO** uma pessoa tenta se cadastrar com um e-mail que já pertence a outra conta
- **ENTÃO** o cadastro é recusado
- **E** nenhuma conta nova é criada

### Requirement: Login OpenID Connect com PKCE
A SPA DEVE (MUST) autenticar o usuário pelo fluxo de código de autorização do OpenID Connect com PKCE (método `S256`), como cliente público e sem segredo, redirecionando o navegador ao provedor de identidade. A senha é digitada somente na página do provedor e nunca passa pela SPA nem pelos serviços do EventFlow.

#### Scenario: Início do login
- **QUANDO** o usuário escolhe "Entrar" na página `/login`
- **ENTÃO** o navegador é redirecionado ao endpoint de autorização do realm `eventflow` com `response_type=code`, `client_id` da SPA, `code_challenge` e `code_challenge_method=S256`

#### Scenario: Retorno com código de autorização
- **QUANDO** o provedor de identidade redireciona o navegador para `/auth/callback` com um código de autorização válido
- **ENTÃO** a SPA troca o código por tokens enviando o `code_verifier` correspondente
- **E** recebe um access token JWT assinado pelo realm, com o emissor do realm, o `sub` do usuário e seus papéis

### Requirement: Erro genérico para credenciais inválidas
O login DEVE (MUST) responder a credenciais inválidas com a mesma mensagem de erro, seja o e-mail inexistente ou a senha incorreta, de modo que a resposta não revele se o e-mail tem conta.

#### Scenario: E-mail sem conta
- **QUANDO** o usuário tenta entrar com um e-mail que não tem conta
- **ENTÃO** a página de login exibe a mensagem de credenciais inválidas
- **E** nenhum token é emitido

#### Scenario: Senha incorreta
- **QUANDO** o usuário tenta entrar com um e-mail cadastrado e uma senha incorreta
- **ENTÃO** a página de login exibe exatamente a mesma mensagem do cenário de e-mail sem conta
- **E** nenhum token é emitido

### Requirement: Falha no retorno do login
A SPA DEVE (MUST) tratar um retorno a `/auth/callback` sem código válido, com erro do provedor ou com `state` desconhecido, exibindo na página `/login` uma mensagem genérica de falha no login, sem guardar tokens.

#### Scenario: Provedor devolve erro
- **QUANDO** o navegador chega a `/auth/callback` com o parâmetro `error`
- **ENTÃO** a SPA exibe a página `/login` com a mensagem "Não foi possível entrar. Tente novamente."
- **E** o usuário continua não autenticado

#### Scenario: State desconhecido
- **QUANDO** o navegador chega a `/auth/callback` com um `state` que não corresponde a nenhum login iniciado na aba
- **ENTÃO** a SPA não troca o código por tokens
- **E** exibe a página `/login` com a mensagem de falha no login

### Requirement: Retorno à página de origem
Após um login ou cadastro concluído, a SPA DEVE (MUST) levar o usuário de volta à página em que ele estava ao iniciar o login. Se não houver página de origem, ou se ela for a própria `/login`, o destino é o catálogo (`/`).

#### Scenario: Login iniciado a partir de uma página protegida
- **QUANDO** o usuário não autenticado está em `/perfil`, escolhe entrar e conclui o login
- **ENTÃO** a SPA volta para `/perfil`

#### Scenario: Login iniciado na própria página de login
- **QUANDO** o usuário abre `/login` diretamente e conclui o login
- **ENTÃO** a SPA vai para `/`

### Requirement: Sessão da SPA
A SPA DEVE (MUST) manter o usuário autenticado na aba enquanto o access token recebido não expirar, inclusive após recarregar a página. Com o access token expirado, a SPA DEVE tratar o usuário como não autenticado. A renovação automática da sessão não faz parte deste requisito.

#### Scenario: Recarregar a página
- **QUANDO** o usuário autenticado recarrega a página na mesma aba antes de o access token expirar
- **ENTÃO** a SPA continua exibindo o usuário como autenticado

#### Scenario: Access token expirado
- **QUANDO** o access token guardado pela SPA já expirou
- **ENTÃO** a SPA exibe o usuário como não autenticado, com o link "Entrar" no cabeçalho
- **E** não envia o token expirado nas chamadas à API
