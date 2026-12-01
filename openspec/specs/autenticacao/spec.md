# autenticacao Specification

## Purpose
Define como uma pessoa obtém identidade no EventFlow: autocadastro com o papel Cliente e login no provedor de identidade (Keycloak) por OpenID Connect com PKCE, e a sessão resultante: mantida pelo IAM com o refresh token em chave-valor, renovada sem ação do usuário e encerrada no logout.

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
- **ENTÃO** a SPA envia o código e o `code_verifier` correspondente ao IAM, sem chamar o endpoint de token do provedor
- **E** recebe do IAM um access token JWT assinado pelo realm, com o emissor do realm, o `sub` do usuário e seus papéis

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
A SPA DEVE (MUST) manter o usuário autenticado enquanto a sessão no IAM for válida, inclusive após recarregar a página, sem guardar tokens no armazenamento do navegador acessível a scripts. O access token fica só em memória, e a sessão é restaurada por uma renovação. Se a renovação falhar, a SPA trata o usuário como não autenticado.

#### Scenario: Recarregar a página
- **QUANDO** o usuário autenticado recarrega a página antes de a sessão expirar
- **ENTÃO** a SPA obtém um novo access token pela renovação da sessão
- **E** continua exibindo o usuário como autenticado

#### Scenario: Access token expirado
- **QUANDO** o access token em memória já expirou e a sessão no IAM ainda é válida
- **ENTÃO** a SPA obtém um novo access token pela renovação, sem ação do usuário
- **E** não envia o token expirado nas chamadas à API

#### Scenario: Sessão inexistente ao abrir a SPA
- **QUANDO** a SPA é aberta e a renovação da sessão responde `401`
- **ENTÃO** a SPA exibe o usuário como não autenticado, com o link "Entrar" no cabeçalho
- **E** não envia `Authorization` nas chamadas à API

#### Scenario: Tokens fora do armazenamento do navegador
- **QUANDO** o usuário está autenticado
- **ENTÃO** nem o access token nem o refresh token estão em `localStorage` ou `sessionStorage`

### Requirement: Início da sessão no IAM
O IAM DEVE (MUST) oferecer `POST /api/iam/sessao`, que recebe o código de autorização, o `code_verifier` e o `redirect_uri` do login, faz a troca no provedor de identidade e devolve o access token e sua validade em segundos. O refresh token do provedor nunca é devolvido. A sessão fica identificada por um cookie `HttpOnly` com valor opaco.

#### Scenario: Código válido
- **QUANDO** a SPA envia a `POST /api/iam/sessao` um código válido com o `code_verifier` correto
- **ENTÃO** o IAM responde `200` com `accessToken` e `expiresIn`
- **E** define um cookie de sessão `HttpOnly`, `SameSite=Strict`, restrito ao caminho `/api/iam/sessao`
- **E** o corpo e os cabeçalhos da resposta não contêm o refresh token do provedor

#### Scenario: Código inválido ou verifier incorreto
- **QUANDO** a SPA envia um código já usado, expirado, ou um `code_verifier` que não corresponde ao `code_challenge`
- **ENTÃO** o IAM responde `401`
- **E** não define cookie de sessão nem grava sessão

#### Scenario: Requisição incompleta
- **QUANDO** a requisição não traz código, `code_verifier` ou `redirect_uri`
- **ENTÃO** o IAM responde `400` sem chamar o provedor de identidade

### Requirement: Validade dos tokens
O access token emitido pelo realm `eventflow` DEVE (MUST) valer 5 minutos. A sessão DEVE expirar após 30 minutos sem renovação ou 10 horas após o login, o que vier primeiro.

#### Scenario: Access token de vida curta
- **QUANDO** um usuário conclui o login
- **ENTÃO** o access token recebido expira 300 segundos após a emissão (`exp − iat = 300`)

#### Scenario: Sessão inativa expira
- **QUANDO** uma sessão fica mais tempo que a inatividade permitida sem ser renovada
- **ENTÃO** a renovação responde `401`

### Requirement: Renovação da sessão
O IAM DEVE (MUST) oferecer `POST /api/iam/sessao/renovacao`, que lê o cookie de sessão e devolve um novo access token. A cada renovação, o valor do cookie é trocado, e o valor anterior deixa de valer. Sem cookie, com cookie desconhecido, revogado ou expirado, ou se o provedor recusar a renovação, a resposta é `401` e o cookie é apagado.

#### Scenario: Renovação de sessão válida
- **QUANDO** a SPA chama a renovação com um cookie de sessão válido
- **ENTÃO** o IAM responde `200` com um novo `accessToken` e `expiresIn`
- **E** define o cookie de sessão com um valor diferente do anterior

#### Scenario: Valor anterior do cookie reutilizado
- **QUANDO** a renovação é chamada com um valor de cookie que já foi trocado por uma renovação anterior
- **ENTÃO** o IAM responde `401`

#### Scenario: Sem cookie de sessão
- **QUANDO** a renovação é chamada sem cookie de sessão
- **ENTÃO** o IAM responde `401`

#### Scenario: Provedor recusa a renovação
- **QUANDO** a sessão existe no IAM, mas o provedor de identidade recusa o refresh token (sessão encerrada no provedor)
- **ENTÃO** o IAM responde `401`, apaga a sessão e o cookie

#### Scenario: Provedor indisponível
- **QUANDO** a renovação é chamada com um cookie válido e o provedor de identidade não responde
- **ENTÃO** o IAM responde `503`
- **E** uma nova renovação com o mesmo cookie, depois que o provedor volta, responde `200`

### Requirement: Refresh token em chave-valor
O IAM DEVE (MUST) guardar o refresh token do provedor no armazenamento chave-valor, numa chave com prefixo `iam:refresh:` derivada por hash do valor do cookie, com TTL igual à validade restante da sessão. O valor do cookie em si não é gravado.

#### Scenario: Sessão gravada com TTL
- **QUANDO** uma sessão é iniciada ou renovada
- **ENTÃO** existe uma chave `iam:refresh:<hash do valor do cookie>` com TTL positivo e não maior que a validade da sessão
- **E** nenhuma chave contém o valor do cookie em claro

#### Scenario: Rotação remove a chave anterior
- **QUANDO** uma sessão é renovada
- **ENTÃO** a chave do valor anterior do cookie não existe mais
- **E** existe a chave do novo valor

#### Scenario: Chave expirada pelo TTL
- **QUANDO** o TTL da chave de uma sessão se esgota
- **ENTÃO** a renovação com esse cookie responde `401`

### Requirement: Logout com revogação
O IAM DEVE (MUST) oferecer `DELETE /api/iam/sessao`, que revoga a sessão do cookie: apaga a chave no armazenamento chave-valor, encerra a sessão no provedor de identidade, apaga o cookie e responde `204`. A operação é idempotente: sem cookie ou com sessão já revogada, também responde `204`.

#### Scenario: Renovação após o logout
- **QUANDO** o usuário faz logout e depois a renovação é chamada com o mesmo valor de cookie
- **ENTÃO** a renovação responde `401`

#### Scenario: Chave removida no logout
- **QUANDO** o usuário faz logout
- **ENTÃO** a chave `iam:refresh:` da sessão não existe mais
- **E** a resposta apaga o cookie de sessão

#### Scenario: Logout repetido
- **QUANDO** o logout é chamado sem cookie ou com uma sessão já revogada
- **ENTÃO** o IAM responde `204`

#### Scenario: Novo login pede a senha
- **QUANDO** o usuário faz logout e depois escolhe "Entrar"
- **ENTÃO** o provedor de identidade exibe o formulário de login em vez de autenticar sem senha

### Requirement: Renovação automática na SPA
A SPA DEVE (MUST) renovar o access token sem ação do usuário: antes de ele expirar e quando uma chamada autenticada à API receber `401`. Nesse caso, renova uma única vez e repete a chamada. Renovações simultâneas na mesma aba viram uma só requisição. Se a renovação falhar, a SPA encerra a sessão local.

#### Scenario: Renovação antes da expiração
- **QUANDO** o usuário está autenticado e o access token se aproxima da expiração
- **ENTÃO** a SPA chama a renovação e passa a usar o novo access token, sem mudar de página

#### Scenario: Chamada com token expirado
- **QUANDO** uma chamada autenticada recebe `401` e a renovação tem sucesso
- **ENTÃO** a SPA repete a chamada uma vez com o novo access token
- **E** entrega o resultado dessa nova tentativa

#### Scenario: Renovação falha durante uma chamada
- **QUANDO** uma chamada autenticada recebe `401` e a renovação também responde `401`
- **ENTÃO** a SPA não repete a chamada
- **E** passa a exibir o usuário como não autenticado

#### Scenario: Chamadas simultâneas com token expirado
- **QUANDO** duas chamadas autenticadas recebem `401` ao mesmo tempo
- **ENTÃO** a SPA faz uma única requisição de renovação
- **E** repete as duas chamadas com o novo access token

### Requirement: Encerrar sessão na SPA
A SPA DEVE (MUST) permitir ao usuário autenticado encerrar a sessão. A SPA chama o logout do IAM, descarta o access token da memória e passa a exibir o usuário como não autenticado, mesmo se a chamada de logout falhar.

#### Scenario: Usuário escolhe sair
- **QUANDO** o usuário autenticado escolhe "Sair"
- **ENTÃO** a SPA chama `DELETE /api/iam/sessao`
- **E** passa a exibir o link "Entrar" no cabeçalho

#### Scenario: Logout sem resposta do servidor
- **QUANDO** o usuário escolhe "Sair" e a chamada de logout falha por erro de rede
- **ENTÃO** a SPA ainda descarta o access token e exibe o usuário como não autenticado
