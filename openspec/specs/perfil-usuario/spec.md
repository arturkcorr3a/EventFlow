# perfil-usuario Specification

## Purpose
Define o perfil local do usuário mantido pelo IAM (`USUARIO`), ligado à conta do provedor de identidade pelo `sub` do JWT, e a consulta desse perfil pelo próprio usuário autenticado.

## Requirements

### Requirement: Consulta do próprio perfil
O IAM DEVE (MUST) expor `GET /api/iam/me`, que devolve `200` com o perfil do usuário dono do access token: `id`, `nome`, `email`, `estado`, `papeis` e `criadoEm`. Os papéis vêm do token, não do banco, e a resposta só lista os papéis da plataforma (`CLIENTE`, `ORGANIZADOR`, `OPERADOR`, `ADMIN`).

#### Scenario: Cliente consulta o perfil
- **QUANDO** um usuário com o papel `CLIENTE` chama `GET /api/iam/me` com um access token válido
- **ENTÃO** o IAM responde `200` com o nome e o e-mail do token, `estado` `ATIVO` e `papeis` igual a `["CLIENTE"]`

#### Scenario: Papéis técnicos do provedor omitidos
- **QUANDO** o access token traz, além de `CLIENTE`, papéis técnicos do provedor como `offline_access` e `default-roles-eventflow`
- **ENTÃO** `papeis` na resposta contém apenas `CLIENTE`

### Requirement: Perfil criado no primeiro acesso
O IAM DEVE (MUST) criar o registro `USUARIO`, com estado `ATIVO`, na primeira chamada autenticada a `GET /api/iam/me` de um `sub` que ainda não tem perfil, guardando o `sub` como identificador da conta no provedor de identidade, além do nome e do e-mail do token. O IAM não guarda senha nem papéis.

#### Scenario: Primeiro acesso de um usuário recém-cadastrado
- **QUANDO** um usuário sem perfil no `iam_db` chama `GET /api/iam/me` com um access token válido
- **ENTÃO** o `iam_db` passa a ter um único `USUARIO` com `keycloak_id` igual ao `sub` do token, estado `ATIVO` e o nome e o e-mail do token
- **E** a resposta traz o `id` e o `criadoEm` desse registro

### Requirement: Perfil atualizado a partir do token
O IAM DEVE (MUST) manter um único `USUARIO` por `sub` e, a cada chamada a `GET /api/iam/me`, atualizar nome e e-mail quando o token trouxer valores diferentes dos guardados, preservando `id`, `estado` e `criadoEm`.

#### Scenario: Chamadas repetidas
- **QUANDO** o mesmo usuário chama `GET /api/iam/me` duas vezes com tokens válidos
- **ENTÃO** continua existindo um único `USUARIO` para o seu `sub`
- **E** as duas respostas trazem o mesmo `id` e o mesmo `criadoEm`

#### Scenario: Nome alterado no provedor de identidade
- **QUANDO** o nome do usuário muda no provedor de identidade e ele chama `GET /api/iam/me` com um token emitido depois da mudança
- **ENTÃO** a resposta e o `USUARIO` guardado trazem o novo nome
- **E** `id` e `criadoEm` não mudam

### Requirement: Perfil exige access token válido
O IAM DEVE (MUST) responder `401` a `GET /api/iam/me` sem access token ou com um token rejeitado: assinatura que não confere com as chaves públicas (JWKS) do realm, emissor diferente do realm configurado ou token expirado. Nesses casos, nenhum perfil é criado ou alterado.

#### Scenario: Requisição sem token
- **QUANDO** um cliente chama `GET /api/iam/me` sem o cabeçalho `Authorization`
- **ENTÃO** o IAM responde `401`
- **E** nenhum `USUARIO` é criado

#### Scenario: Token expirado
- **QUANDO** um cliente chama `GET /api/iam/me` com um access token cuja expiração já passou
- **ENTÃO** o IAM responde `401`

#### Scenario: Token de outro emissor
- **QUANDO** um cliente chama `GET /api/iam/me` com um token assinado por outra chave ou emitido por outro emissor
- **ENTÃO** o IAM responde `401`
- **E** nenhum `USUARIO` é criado ou alterado
