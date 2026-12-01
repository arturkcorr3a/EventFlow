# gestao-usuarios Specification

## Purpose
Define a gestão das contas da plataforma pelo Admin: a busca paginada das contas do provedor de identidade, a atribuição e a remoção dos papéis `OPERADOR` e `ADMIN`, o bloqueio e o desbloqueio de contas com efeito no login e na sessão, e a tela da SPA para isso.

## Requirements

### Requirement: Gestão de usuários restrita ao Admin
O IAM DEVE (MUST) responder `401` a toda chamada a `/api/iam/admin/usuarios/**` sem access token válido e `403` a quem tem token válido sem o papel `ADMIN`, sem consultar nem alterar nada no provedor de identidade. Os papéis `CLIENTE`, `ORGANIZADOR` e `OPERADOR` não substituem `ADMIN`.

#### Scenario: Sem token
- **QUANDO** `GET /api/iam/admin/usuarios` é chamado sem o cabeçalho `Authorization`
- **ENTÃO** o IAM responde `401`

#### Scenario: Operador tenta bloquear uma conta
- **QUANDO** um usuário com os papéis `CLIENTE` e `OPERADOR`, sem `ADMIN`, chama `POST /api/iam/admin/usuarios/{id}/bloquear`
- **ENTÃO** o IAM responde `403`
- **E** a conta continua habilitada no provedor de identidade

#### Scenario: Cliente tenta dar um papel
- **QUANDO** um usuário só com o papel `CLIENTE` chama `PUT /api/iam/admin/usuarios/{id}/papeis/OPERADOR`
- **ENTÃO** o IAM responde `403`
- **E** a conta continua sem o papel `OPERADOR`

### Requirement: Busca paginada de contas
O IAM DEVE (MUST) expor `GET /api/iam/admin/usuarios`, que devolve `200` com uma página das contas do provedor de identidade, inclusive as que nunca abriram o perfil, no formato `itens`, `total`, `page`, `size` e `totalPages`. `page` começa em 0 (padrão 0) e `size` vai de 1 a 100 (padrão 20); a ordem é estável entre as páginas. Contas técnicas de clientes do provedor não aparecem.

#### Scenario: Paginação
- **QUANDO** a busca casa com 3 contas e o Admin pede `page=1&size=2`
- **ENTÃO** a resposta traz 1 conta, `total` 3, `page` 1, `size` 2 e `totalPages` 2
- **E** essa conta não aparece na página 0

#### Scenario: Conta sem perfil local
- **QUANDO** uma conta foi criada no provedor de identidade e nunca chamou `GET /api/iam/me`
- **ENTÃO** ela aparece na busca

#### Scenario: Página ou tamanho inválidos
- **QUANDO** o Admin pede `page=-1`, `size=0` ou `size=101`
- **ENTÃO** o IAM responde `400` com `codigo` `REQUISICAO_INVALIDA`

### Requirement: Busca por nome ou e-mail
A busca DEVE (MUST) aceitar o parâmetro opcional `busca`, com até 100 caracteres. Cada palavra informada casa com um trecho do nome, do sobrenome, do e-mail ou do login da conta, sem diferenciar maiúsculas, e a conta precisa casar com todas as palavras. Sem `busca`, ou com `busca` em branco, a resposta traz todas as contas.

#### Scenario: Busca por trecho do nome
- **QUANDO** existe a conta de "Maria Silveira Prado" e o Admin busca `ilveir`
- **ENTÃO** a resposta traz essa conta

#### Scenario: Busca por nome e sobrenome
- **QUANDO** o Admin busca `maria prado`
- **ENTÃO** a resposta traz a conta de "Maria Silveira Prado"
- **E** não traz contas que só tenham uma das duas palavras

#### Scenario: Busca por e-mail
- **QUANDO** o Admin busca o e-mail de uma conta em letras maiúsculas
- **ENTÃO** a resposta traz essa conta

#### Scenario: Busca longa demais
- **QUANDO** o Admin envia `busca` com mais de 100 caracteres
- **ENTÃO** o IAM responde `400` com `codigo` `REQUISICAO_INVALIDA`

### Requirement: Dados de cada conta na busca
Cada item da busca DEVE (MUST) trazer `id` (o identificador da conta no provedor, o mesmo `sub` dos tokens), `nome` (nome e sobrenome), `email`, `estado` (`ATIVO` ou `BLOQUEADO`, conforme a conta esteja habilitada no provedor) e `papeis`, só com os papéis da plataforma (`CLIENTE`, `ORGANIZADOR`, `OPERADOR`, `ADMIN`) efetivos da conta, inclusive os herdados do papel padrão do realm.

#### Scenario: Conta de autocadastro
- **QUANDO** o Admin busca uma conta criada pelo autocadastro
- **ENTÃO** o item traz o nome, o e-mail, `estado` `ATIVO` e `papeis` igual a `["CLIENTE"]`
- **E** não traz papéis técnicos do provedor, como `offline_access`

#### Scenario: Conta com papéis atribuídos e bloqueada
- **QUANDO** uma conta tem os papéis `OPERADOR` e `ADMIN` e está bloqueada
- **ENTÃO** o item traz `papeis` com `CLIENTE`, `OPERADOR` e `ADMIN` e `estado` `BLOQUEADO`

### Requirement: Atribuição e remoção de Operador e Admin
O IAM DEVE (MUST) expor `PUT /api/iam/admin/usuarios/{id}/papeis/{papel}`, que atribui o papel à conta, e `DELETE` na mesma rota, que o remove, ambos respondendo `204` para `OPERADOR` e `ADMIN`. As duas operações são idempotentes. O papel entra ou sai do próximo access token emitido para a conta.

#### Scenario: Admin dá o papel Operador
- **QUANDO** o Admin chama `PUT /api/iam/admin/usuarios/{id}/papeis/OPERADOR` para uma conta só com `CLIENTE`
- **ENTÃO** o IAM responde `204`
- **E** a conta passa a ter `OPERADOR` no provedor e no próximo access token

#### Scenario: Admin tira o papel Operador
- **QUANDO** o Admin chama `DELETE /api/iam/admin/usuarios/{id}/papeis/OPERADOR` para uma conta com `OPERADOR`
- **ENTÃO** o IAM responde `204`
- **E** o próximo access token da conta não traz `OPERADOR`

#### Scenario: Admin dá e tira o papel Admin de outra conta
- **QUANDO** o Admin atribui e depois remove `ADMIN` de outra conta
- **ENTÃO** as duas chamadas respondem `204`
- **E** a conta tem `ADMIN` depois da primeira e não tem depois da segunda

#### Scenario: Atribuição repetida
- **QUANDO** o Admin atribui `OPERADOR` a uma conta que já o tem
- **ENTÃO** o IAM responde `204` e a conta continua com `OPERADOR`

#### Scenario: Conta inexistente
- **QUANDO** o Admin atribui um papel a um `id` que não corresponde a nenhuma conta
- **ENTÃO** o IAM responde `404` com `codigo` `USUARIO_NAO_ENCONTRADO`

#### Scenario: Papel desconhecido ou identificador inválido
- **QUANDO** o Admin chama a rota com o papel `GERENTE` ou com um `id` que não é UUID
- **ENTÃO** o IAM responde `400` com `codigo` `REQUISICAO_INVALIDA`

### Requirement: Papéis fora da gestão de usuários
O IAM DEVE (MUST) recusar com `422` e `codigo` `PAPEL_NAO_GERENCIAVEL` a atribuição ou a remoção de `ORGANIZADOR`, que só muda pelo credenciamento de organizadores, e de `CLIENTE`, o papel padrão de toda conta, sem alterar nada no provedor de identidade.

#### Scenario: Admin tenta dar o papel Organizador
- **QUANDO** o Admin chama `PUT /api/iam/admin/usuarios/{id}/papeis/ORGANIZADOR`
- **ENTÃO** o IAM responde `422` com `codigo` `PAPEL_NAO_GERENCIAVEL`
- **E** a conta continua sem `ORGANIZADOR`

#### Scenario: Admin tenta tirar o papel Cliente
- **QUANDO** o Admin chama `DELETE /api/iam/admin/usuarios/{id}/papeis/CLIENTE`
- **ENTÃO** o IAM responde `422` com `codigo` `PAPEL_NAO_GERENCIAVEL`
- **E** a conta continua com `CLIENTE`

### Requirement: Admin não age contra a própria conta
O IAM DEVE (MUST) recusar com `409` e `codigo` `PROPRIA_CONTA`, sem alterar nada, a remoção do papel `ADMIN` da conta do próprio Admin que chama e o bloqueio da própria conta. As demais operações sobre a própria conta, como tirar dela o papel `OPERADOR`, são permitidas.

#### Scenario: Admin tenta tirar o próprio papel Admin
- **QUANDO** o Admin chama `DELETE /api/iam/admin/usuarios/{id}/papeis/ADMIN` com o `id` da sua própria conta
- **ENTÃO** o IAM responde `409` com `codigo` `PROPRIA_CONTA`
- **E** a conta continua com `ADMIN`

#### Scenario: Admin tenta bloquear a própria conta
- **QUANDO** o Admin chama `POST /api/iam/admin/usuarios/{id}/bloquear` com o `id` da sua própria conta
- **ENTÃO** o IAM responde `409` com `codigo` `PROPRIA_CONTA`
- **E** a conta continua habilitada

### Requirement: Bloqueio de conta
O IAM DEVE (MUST) expor `POST /api/iam/admin/usuarios/{id}/bloquear`, que responde `204` depois de desabilitar a conta no provedor de identidade, encerrar todas as sessões dela no provedor e, se a pessoa tiver perfil local, gravar `USUARIO.estado` como `BLOQUEADO`. Bloquear uma conta já bloqueada também responde `204`.

#### Scenario: Conta bloqueada não entra
- **QUANDO** o Admin bloqueia uma conta e a pessoa tenta entrar com a senha correta
- **ENTÃO** o provedor de identidade recusa o login e nenhum token é emitido
- **E** a busca mostra a conta com `estado` `BLOQUEADO`

#### Scenario: Sessão aberta deixa de renovar
- **QUANDO** a pessoa tinha uma sessão iniciada pelo IAM e o Admin bloqueia a conta
- **ENTÃO** a próxima `POST /api/iam/sessao/renovacao` com o cookie dessa sessão responde `401` e apaga o cookie

#### Scenario: Perfil local marcado
- **QUANDO** o Admin bloqueia uma conta que tem `USUARIO` no `iam_db`
- **ENTÃO** o `USUARIO.estado` dessa conta passa a `BLOQUEADO`

#### Scenario: Conta sem perfil local
- **QUANDO** o Admin bloqueia uma conta que nunca abriu o perfil
- **ENTÃO** o IAM responde `204` e nenhum `USUARIO` é criado

#### Scenario: Access token já emitido
- **QUANDO** a conta é bloqueada enquanto a pessoa tem um access token ainda válido
- **ENTÃO** esse token continua aceito até a sua expiração, no máximo 5 minutos depois de emitido

### Requirement: Desbloqueio de conta
O IAM DEVE (MUST) expor `POST /api/iam/admin/usuarios/{id}/desbloquear`, que responde `204` depois de habilitar a conta no provedor de identidade e, se a pessoa tiver perfil local, gravar `USUARIO.estado` como `ATIVO`. As sessões encerradas no bloqueio não voltam: a pessoa precisa entrar de novo.

#### Scenario: Conta desbloqueada volta a entrar
- **QUANDO** o Admin desbloqueia uma conta bloqueada e a pessoa entra com a senha correta
- **ENTÃO** o provedor de identidade emite os tokens
- **E** a busca mostra a conta com `estado` `ATIVO`
- **E** o `USUARIO.estado` dessa conta, se existir, volta a `ATIVO`

#### Scenario: Sessão anterior ao bloqueio
- **QUANDO** a conta é desbloqueada e a renovação é chamada com o cookie de uma sessão aberta antes do bloqueio
- **ENTÃO** o IAM responde `401`

### Requirement: Provedor de identidade antes do banco
O IAM DEVE (MUST) alterar a conta no provedor de identidade antes de gravar `USUARIO.estado`. Se o provedor estiver indisponível ou recusar a alteração, responde `503` com `codigo` `PROVEDOR_INDISPONIVEL` e não grava nada. Se a gravação falhar depois de o provedor mudar a conta, a habilitação da conta volta ao que era.

#### Scenario: Provedor fora do ar ao bloquear
- **QUANDO** o Admin bloqueia uma conta e o provedor de identidade não responde
- **ENTÃO** o IAM responde `503` com `codigo` `PROVEDOR_INDISPONIVEL`
- **E** o `USUARIO.estado` da conta não muda

#### Scenario: Provedor fora do ar ao buscar ou mudar papel
- **QUANDO** o Admin busca contas ou altera um papel e o provedor de identidade não responde
- **ENTÃO** o IAM responde `503` com `codigo` `PROVEDOR_INDISPONIVEL`

#### Scenario: Falha ao gravar depois de bloquear no provedor
- **QUANDO** a conta é desabilitada no provedor, mas a gravação de `USUARIO.estado` falha
- **ENTÃO** o IAM habilita a conta de novo no provedor e responde com erro

### Requirement: Alterações registradas na auditoria
As alterações feitas pela gestão de usuários DEVEM (MUST) aparecer na auditoria de credenciais como as de qualquer outra origem: cada atribuição ou remoção de papel como `ALTERACAO_PAPEL` e cada bloqueio como `BLOQUEIO` com motivo `ADMIN`. O desbloqueio não gera registro.

#### Scenario: Papel dado pela gestão de usuários
- **QUANDO** o Admin dá e depois tira o papel `OPERADOR` de uma conta pela gestão de usuários
- **ENTÃO** a auditoria da conta traz dois registros `ALTERACAO_PAPEL`, com operações `ATRIBUICAO` e `REMOCAO` e papéis `["OPERADOR"]`

#### Scenario: Bloqueio pela gestão de usuários
- **QUANDO** o Admin bloqueia e depois desbloqueia uma conta pela gestão de usuários
- **ENTÃO** a auditoria da conta traz um único registro `BLOQUEIO`, com motivo `ADMIN`

### Requirement: Página de gestão de usuários na SPA
A SPA DEVE (MUST) ter a página `/admin/usuarios`, com um campo de busca por nome ou e-mail e uma tabela paginada com nome, e-mail, papéis e situação ("Ativa" ou "Bloqueada") de cada conta. Cada linha oferece dar ou tirar Operador e Admin e bloquear ou desbloquear, conforme a situação; depois de uma ação, a lista é recarregada.

#### Scenario: Admin busca por nome
- **QUANDO** o Admin digita "maria" no campo de busca e escolhe "Buscar"
- **ENTÃO** a SPA chama `GET /api/iam/admin/usuarios` com o access token, `busca=maria` e `page=0`
- **E** mostra as contas na tabela com os papéis e a situação

#### Scenario: Navegação entre páginas
- **QUANDO** a resposta tem mais de uma página e o Admin escolhe "Próxima"
- **ENTÃO** a SPA pede a página seguinte com a mesma busca

#### Scenario: Admin dá o papel Operador
- **QUANDO** o Admin escolhe "Tornar Operador" numa conta sem `OPERADOR`
- **ENTÃO** a SPA chama `PUT /api/iam/admin/usuarios/{id}/papeis/OPERADOR` e recarrega a lista

#### Scenario: Ações conforme a conta
- **QUANDO** uma conta tem `OPERADOR`, não tem `ADMIN` e está bloqueada
- **ENTÃO** a linha oferece "Remover Operador", "Tornar Admin" e "Desbloquear"
- **E** não oferece "Tornar Operador", "Remover Admin" nem "Bloquear"

#### Scenario: Admin bloqueia uma conta
- **QUANDO** o Admin escolhe "Bloquear" numa conta ativa
- **ENTÃO** a SPA chama `POST /api/iam/admin/usuarios/{id}/bloquear` e recarrega a lista

#### Scenario: Ação recusada
- **QUANDO** a API responde `409` com `codigo` `PROPRIA_CONTA`, ou `503`, a uma ação
- **ENTÃO** a SPA mostra uma mensagem própria do erro e mantém a lista

#### Scenario: Usuário sem o papel Admin
- **QUANDO** a busca responde `403`
- **ENTÃO** a SPA mostra "Acesso negado: esta página é exclusiva de administradores." e nenhuma ação

#### Scenario: Sem sessão
- **QUANDO** um visitante sem sessão abre `/admin/usuarios`
- **ENTÃO** a SPA oferece "Entrar" e não chama a API
