# Design

## Context

Motivação e escopo em `proposal.md`; requisitos em `specs/gestao-usuarios/spec.md` e no delta de `specs/autorizacao-rbac/spec.md`.

Estado atual que molda a abordagem (`develop` em bf15ebf, depois da US-14, da US-15 e da US-17):

- **Segurança:** o `SecurityConfig` do IAM já exige `ROLE_ADMIN` em `/api/iam/admin/**`, a partir de `realm_access.roles`. A SPA protege `/admin` e abaixo pelo `RoleGuard` (US-14).
- **Admin API do Keycloak:** dois adaptadores pedem, cada um, o token de client credentials do `eventflow-iam` com `scope=kc-admin-api` (sem esse escopo, o Keycloak 26.8 responde `401`): o `KeycloakRoleAdmin` (US-15, porta `RoleAdmin`, sem cache) e o `KeycloakEventSource` (US-17, com cache até 30 s antes de expirar e descarte num `401`). A configuração comum é `eventflow.keycloak-admin`. A service account já tem `manage-users`, `view-users`, `query-users`, `view-realm` e `view-events`.
- **Sessão (US-13):** o refresh token fica no Redis em `iam:refresh:<hash do cookie>`, sem índice por usuário. A renovação traduz o `400` do endpoint de token do Keycloak (`invalid_grant`) em `401`, apagando a sessão e o cookie.
- **Perfil (US-12):** `USUARIO` só nasce no primeiro `GET /api/iam/me`; `estado` é sempre `ATIVO` até aqui. O `UsuarioService.syncProfile` preserva o estado gravado.
- **Auditoria (US-17):** o worker importa os admin events do Keycloak; `CREATE`/`DELETE` de role mapping vira `ALTERACAO_PAPEL` e `UPDATE` de usuário com `updated_enabled=false` vira `BLOQUEIO` (motivo `ADMIN`).

Fatos verificados num Keycloak 26.8.2 com o realm do repositório (contêiner avulso, antes de escrever este design):

- `GET /users?search=` separa o texto por espaços e exige que cada palavra case com o login, o nome, o sobrenome ou o e-mail (E entre palavras). Cada palavra casa por prefixo, ou por trecho quando vem entre `*`. Não diferencia maiúsculas. `maria prado` não encontra "Maria Silveira Prado"; `*maria* *prado*` encontra. `GET /users/count?search=` aplica o mesmo filtro. A conta técnica da service account não aparece em nenhum dos dois.
- `PUT /users/{id}` com só `{"enabled": false}` desabilita a conta e preserva nome e e-mail.
- Com a conta desabilitada, o login por senha responde `invalid_grant` ("Account disabled") e a renovação de um refresh token já emitido responde `400 invalid_grant` ("User disabled"). Depois de `POST /users/{id}/logout`, a renovação responde `400 invalid_grant` ("Session not active"), inclusive depois de a conta ser reabilitada.
- Para um `id` inexistente (ou que não é UUID), `GET /users/{id}`, `POST /users/{id}/logout` e os role mappings respondem `404`.
- `GET /users/{id}/role-mappings/realm/composite` traz os papéis efetivos (`CLIENTE` vem do `default-roles-eventflow`), enquanto `/role-mappings/realm` traz só os diretos.

## Goals / Non-Goals

**Goals:**

- Cada cenário da spec coberto por teste automatizado, com um teste de integração contra o Keycloak real que exercita busca, papéis, bloqueio (login e renovação), desbloqueio, proteções, `403` e a auditoria.
- Consolidar o token da Admin API num componente só, sem mudar o comportamento dos adaptadores existentes nem os testes deles.

**Non-Goals:**

- Revogar o access token já emitido. Ele é validado localmente por todos os serviços pelo JWKS (US-14) e vale no máximo 5 minutos.
- Apagar na hora as chaves `iam:refresh:` da conta bloqueada. Elas deixam de servir (D4) e somem na próxima tentativa de renovação ou pelo TTL.
- Revogar as sessões do organizador suspenso (US-15). Fica como próximo passo: o mesmo `logout` da porta nova serve para isso.
- Cache do resultado da busca ou dos papéis.

## Decisions

### D1. Fonte da busca: o Keycloak

A busca lê as contas da Admin API (`/users` e `/users/count`), não do `iam_db`. O `iam_db` só tem quem já chamou `GET /api/iam/me`, e o Admin precisa ver, por exemplo, a conta que acabou de criar no console para dar a ela o papel Operador. Os papéis também só existem no Keycloak (modelo de dados, seção 4). O `id` de cada item é o id da conta no Keycloak (o `sub`), que é o que as rotas de alteração recebem.

*Alternativa descartada:* listar o `iam_db` e completar com o Keycloak. Deixaria de fora as contas sem perfil e manteria duas fontes para a paginação.

### D2. Busca, paginação e papéis de cada conta

- **Texto:** o IAM separa `busca` por espaços, tira `*` e `"` de cada palavra (para o texto do Admin não virar sintaxe do Keycloak) e envia `*palavra*` para cada uma. Assim a busca casa trechos ("ilveir" encontra "Silveira") e todas as palavras precisam casar, como diz a spec. `busca` vazia ou em branco lista todas. Mais de 100 caracteres responde `400`.
- **Página:** `first = page × size`, `max = size`, mais `/users/count` com o mesmo filtro para o `total`. Com `total` zero, a lista não é pedida. A ordem é a do Keycloak (pelo login), estável entre páginas. Não há trava entre a contagem e a lista: uma conta criada entre as duas chamadas pode deslocar a página, o que é aceitável numa tela administrativa.
- **Campos:** `briefRepresentation=true` traz id, login, nome, sobrenome, e-mail e `enabled`. `nome` é nome e sobrenome juntos; sem nenhum dos dois, o login. `estado` é `ATIVO` se `enabled`, senão `BLOQUEADO`. A trava temporária por força bruta não muda `enabled` e não aparece como bloqueio (a permanente, sim).
- **Papéis:** a lista de usuários do Keycloak não traz papéis. Para cada conta da página, o adaptador lê `/users/{id}/role-mappings/realm/composite` e filtra os papéis da plataforma (`Papel`). São até `size` chamadas a mais (20 no padrão, 100 no máximo), aceitável para uma tela do Admin.

*Alternativas descartadas:* (a) `GET /roles/{papel}/users` para cada papel da plataforma e cruzar com a página: não tem limite natural de tamanho (todos os clientes têm `CLIENTE`); (b) `briefRepresentation=false`: o campo `realmRoles` da representação não é preenchido nas consultas.

### D3. Papéis gerenciáveis e proteções no domínio

Duas regras puras, no `domain`, sem Spring:

- `Papel.isManagedByAdmin()`: verdadeiro só para `OPERADOR` e `ADMIN`. `ORGANIZADOR` fica de fora porque muda junto com `ORGANIZADOR.estado` no credenciamento (US-15, D4 de lá); mudar o papel por aqui deixaria a solicitação `APROVADO` sem papel, ou o contrário. `CLIENTE` vem do papel padrão do realm (`default-roles-eventflow`, composto), então removê-lo do mapeamento direto não teria efeito.
- `GestaoConta.checkRoleChange(autor, conta, papel, atribuir)` e `GestaoConta.checkBlock(autor, conta)`: lançam `PapelNaoGerenciavelException` (`422`) e `PropriaContaException` (`409`). O `autor` é o `sub` do token de quem chama. Só a remoção do próprio `ADMIN` e o bloqueio da própria conta são recusados: como o Admin nunca consegue se tirar, sempre resta ao menos um Admin, sem precisar contar quantos existem.

As regras rodam antes de qualquer chamada ao Keycloak. A ordem das verificações é: rota e parâmetros (`400`), papel gerenciável (`422`), própria conta (`409`), existência da conta (`404`), provedor (`503`).

*Alternativa descartada:* impedir a remoção do último Admin contando os Admins no Keycloak. Mais cara e sujeita a corrida; a regra da própria conta já garante o mesmo efeito.

### D4. Bloqueio e desbloqueio

Bloquear:

1. Regras do domínio (D3) e `GET /users/{id}` (`404` se não existir).
2. `PUT /users/{id}` com `{"enabled": false}`.
3. `POST /users/{id}/logout`, que encerra todas as sessões da conta no Keycloak.
4. `UPDATE usuario SET estado = 'BLOQUEADO' WHERE keycloak_id = :id` (nenhuma linha se não houver perfil; o perfil não é criado).

Efeito na sessão do IAM, sem mudar o `SessaoService`: a próxima renovação leva o refresh token ao Keycloak, que responde `400 invalid_grant`; o IAM já traduz isso em `401`, apaga a chave `iam:refresh:` e o cookie (spec `autenticacao`, cenário "Provedor recusa a renovação"). Os dois passos no Keycloak se completam: desabilitar recusa novos logins e renovações, e o logout garante que as sessões abertas não sobrevivem ao desbloqueio (verificado: depois do logout, a renovação responde "Session not active" mesmo com a conta reabilitada). O desbloqueio, portanto, exige um novo login, como diz a spec.

**Conflito apontado com a arquitetura C4 (§5.1, Serviço de Autenticação e Sessão):** o documento diz que "a remoção no bloqueio de conta fica para a US-16", ou seja, apagar as sessões do Redis no bloqueio. O Redis não tem índice por usuário (só `iam:refresh:<hash do cookie>`), e criar um exigiria mudar o formato das chaves da US-13. A decisão é encerrar as sessões no Keycloak, o que torna as chaves inúteis na hora; elas somem na tentativa seguinte de renovação ou pelo TTL (até 30 minutos). A linha do documento é atualizada.

Desbloquear: `GET /users/{id}`, `PUT` com `{"enabled": true}` e `UPDATE ... SET estado = 'ATIVO'`. Bloquear ou desbloquear de novo é idempotente.

O access token já emitido continua válido até expirar (no máximo 5 minutos, spec `autenticacao`), porque os serviços o validam localmente. Fica documentado no README e no PR.

### D5. Ordem e consistência com o banco

Como na US-15 (D4 de lá), o Keycloak muda primeiro e o banco depois:

- **Keycloak falha (qualquer passo):** `503 PROVEDOR_INDISPONIVEL`, nada é gravado. Se o `PUT` passou e o `logout` falhou, a conta fica desabilitada no Keycloak com `USUARIO.estado` ainda `ATIVO`. A divergência fica do lado seguro (a conta não entra), a tela mostra a conta como bloqueada (D1) e repetir o bloqueio converge, porque os dois passos são idempotentes.
- **Banco falha depois do Keycloak:** o IAM devolve `enabled` ao valor anterior (compensação) e propaga o erro (`500`). Se a compensação também falhar, registra um `ERROR` com a conta e o valor esperado. As sessões encerradas não são restauradas, o que é inofensivo.
- **Papéis:** não há gravação no banco (os papéis só existem no Keycloak), então não há compensação. A porta `RoleAdmin` da US-15 é reutilizada sem mudança.

`USUARIO.estado` é um espelho do Keycloak para o `iam_db` (o modelo de dados o tem desde a US-12). A fonte de verdade da habilitação é o Keycloak.

*Alternativa descartada:* banco primeiro. Um Keycloak fora do ar deixaria `BLOQUEADO` no banco com a conta ainda entrando.

### D6. Rotas e erros

| Rota | Sucesso | Erros |
|---|---|---|
| `GET /api/iam/admin/usuarios?busca&page&size` | `200` página | `400 REQUISICAO_INVALIDA`, `503` |
| `PUT /api/iam/admin/usuarios/{id}/papeis/{papel}` | `204` | `400`, `404 USUARIO_NAO_ENCONTRADO`, `422 PAPEL_NAO_GERENCIAVEL`, `503` |
| `DELETE /api/iam/admin/usuarios/{id}/papeis/{papel}` | `204` | os mesmos e `409 PROPRIA_CONTA` |
| `POST /api/iam/admin/usuarios/{id}/bloquear` | `204` | `400`, `404`, `409 PROPRIA_CONTA`, `503` |
| `POST /api/iam/admin/usuarios/{id}/desbloquear` | `204` | `400`, `404`, `503` |

- `PUT`/`DELETE` no recurso do papel, porque atribuir e remover são idempotentes e o papel identifica o recurso. Bloquear e desbloquear seguem o estilo de ação da US-15 (`/aprovar`, `/suspender`).
- Respostas `204` sem corpo: a SPA recarrega a lista depois de cada ação, como na US-15.
- Corpo de erro `{codigo, mensagem}` (`ErroResponse` da US-15). `422` para papel fora da gestão (a requisição é válida, mas a operação não se aplica àquele papel) e `409` para a própria conta (conflito com quem chama), seguindo o uso de `409` da US-15 para operações recusadas pelo estado.
- `503` vem da `IdentityProviderUnavailableException`, a mesma da US-13 e da US-15.

### D7. Componente comum do token da Admin API

`keycloak/KeycloakAdminToken` (pacote `keycloak`, não público) concentra o que estava duplicado: o endpoint de token e a base `/admin/realms/<realm>` (derivados de `KEYCLOAK_URL` e do caminho de `KEYCLOAK_ISSUER_URI`), o pedido por client credentials com `scope=kc-admin-api`, a ausência do segredo e o cache do token até 30 s antes de expirar, com `forget()` para descartá-lo quando a Admin API responde `401`. É um `@Component` único, configurado por `eventflow.keycloak-admin`.

- `KeycloakEventSource` (US-17) passa a usá-lo sem mudar o comportamento (já tinha cache).
- `KeycloakRoleAdmin` (US-15) passa a reutilizar o token entre chamadas e a descartá-lo num `401`. É a melhoria registrada como próximo passo no design da US-15. O resto não muda.
- `KeycloakUserDirectory` (novo) implementa a porta `application/UserDirectory`: `search`, `count`, `find`, `setEnabled` e `logout`. Usa as mesmas regras de erro dos outros: `404` em `find` vira `Optional.empty()`; qualquer outra recusa ou falha de rede vira `IdentityProviderUnavailableException`. Timeouts de 2 s (conexão) e 5 s (leitura), como no `KeycloakRoleAdmin`.
- Os construtores com texto (URL, issuer, cliente, segredo) que os testes da US-15 e da US-17 usam continuam existindo e criam um `KeycloakAdminToken` próprio. O Spring usa o construtor que recebe o componente (`@Autowired`). Os testes existentes não mudam.
- As mensagens de erro do token ficam as do `KeycloakEventSource` ("client credentials", "without a token", "KEYCLOAK_CLIENT_SECRET"), que os testes já verificam.

*Alternativa descartada:* um cliente genérico da Admin API com todas as operações. Misturaria três portas com responsabilidades diferentes num adaptador só.

### D8. Camadas e nomes

| Pacote | Classe | Papel |
|---|---|---|
| `domain` | `ContaUsuario`, `GestaoConta`, `PapelNaoGerenciavelException`, `PropriaContaException`; `Papel.isManagedByAdmin()` | Conta como o provedor a vê e regras de D3 |
| `application` | `UserDirectory` (porta), `AdminUsuarioService`, `UsuarioNaoEncontradoException`; `UsuarioRepository.updateEstado` | Casos de uso de D2, D4 e D5 |
| `persistence` | `JdbcUsuarioRepository.updateEstado` | `UPDATE` por `keycloak_id` |
| `keycloak` | `KeycloakAdminToken`, `KeycloakUserDirectory`; `KeycloakRoleAdmin` e `KeycloakEventSource` refatorados | D7 |
| `api` | `AdminUsuarioController`, `ContaUsuarioResponse`, `AdminUsuarioExceptionHandler` | Rotas e erros de D6 |

`ContaUsuario` fica no `domain` (é a conta de uma pessoa, termo do domínio) e aceita nome e e-mail vazios, porque contas criadas no console podem não tê-los, ao contrário do `Usuario` do perfil.

### D9. SPA

`pages/admin/UsuariosPage.tsx` e `api/usuarios.ts`, no molde da `OrganizadoresPage`: `authRequest` do contexto, campo "Buscar por nome ou e-mail" com o botão "Buscar" (volta para a página 0), tabela com nome, e-mail, papéis em português (Cliente, Organizador, Operador, Admin), situação ("Ativa"/"Bloqueada") e ações. Os botões aparecem conforme a conta: "Tornar Operador" ou "Remover Operador", "Tornar Admin" ou "Remover Admin", "Bloquear" ou "Desbloquear", com `aria-label` que inclui o nome. A página não esconde ações da própria conta: a SPA não lê o `sub` e quem decide é a API (`409 PROPRIA_CONTA` com mensagem própria). `403` mostra "Acesso negado: esta página é exclusiva de administradores." A rota entra em `routes.tsx` logo após `/admin/organizadores`, e o hub ganha o link "Usuários" entre "Organizadores" e "Auditoria de credenciais".

### D10. Testes

- **Unitários (domínio):** `GestaoContaTest` e `PapelTest` (papéis gerenciáveis, própria conta) e `ContaUsuarioTest`.
- **Unitários (aplicação, Mockito):** `AdminUsuarioServiceTest`: paginação (`first`, `max`, contagem zero), regras antes do Keycloak, `404`, ordem `setEnabled` → `logout` → banco, `503` sem gravar, compensação quando o banco falha e quando a compensação falha.
- **Unitários (adaptadores):** `KeycloakAdminTokenTest` e `KeycloakUserDirectoryTest` contra um servidor HTTP local (parâmetros da busca com `*`, `briefRepresentation`, `first`/`max`, papéis compostos, `PUT` parcial, `logout`, `404` → vazio, `5xx`, conexão recusada, `401` descarta o token). Os testes existentes do `KeycloakRoleAdmin` e do `KeycloakEventSource` passam sem mudança.
- **`@WebMvcTest`:** `AdminUsuarioControllerTest` com o `SecurityConfig`: `401`, `403` (inclusive `OPERADOR` e `ORGANIZADOR`), `400` de página, tamanho, busca, papel e UUID, `422`, `409`, `404`, `503`, `204` com o `sub` como autor.
- **`UsuarioPersistenceIT`:** `updateEstado` com e sem perfil.
- **`UsuarioKeycloakIT`** (Keycloak 26.8.2, PostgreSQL, Redis e IAM reais, `AUDITORIA_INTERVALO=1s`): busca por trecho do nome, por nome e sobrenome, por e-mail em maiúsculas e paginação; conta sem perfil na busca; dar e tirar `OPERADOR` e `ADMIN` conferindo o token; `422` para `ORGANIZADOR` e `CLIENTE`; `409` da própria conta; `403` de não-admin; bloqueio com login recusado, renovação `401` pela rota de sessão e `USUARIO.estado`; desbloqueio com novo login e sessão antiga ainda `401`; registros `ALTERACAO_PAPEL` e `BLOQUEIO` na auditoria e nenhum registro do desbloqueio. Contas criadas por um auxiliar de teste com nome e sobrenome escolhidos.
- **`503` com o Keycloak fora:** no `AdminUsuarioControllerTest` e no `KeycloakUserDirectoryTest` (porta fechada), sem derrubar o contêiner do IT.
- **Vitest:** cenários da página e o link do hub.

## Risks / Trade-offs

- [Access token ainda válido depois do bloqueio] Até 5 minutos de uso com o token já emitido. → Limitação documentada; a renovação falha na hora, e uma revogação imediata exigiria consultar o IAM ou uma lista de revogação em cada serviço.
- [Chamadas por página] Até 1 + 1 + `size` chamadas ao Keycloak por busca. → `size` limitado a 100 e padrão 20; ação manual e rara.
- [Papel herdado] Se `ADMIN` ou `OPERADOR` chegar por um papel composto ou grupo criado no console, a busca o mostra, mas a remoção só tira o mapeamento direto. → O realm do repositório não usa grupos nem compostos para esses papéis; documentado.
- [Perfil criado depois do bloqueio] Com o access token ainda válido, uma pessoa sem perfil que chame `GET /api/iam/me` logo após o bloqueio ganha um `USUARIO` `ATIVO`. → Janela de no máximo 5 minutos, sem efeito no acesso (a conta não renova nem entra); o espelho se corrige no desbloqueio ou num novo bloqueio.
- [Conflitos com outras histórias] `pages/pages.tsx`, `routes.tsx` e `RoleGuard.test.tsx` (hub) também são tocados por histórias da SPA; linhas distintas.

## Migration Plan

- Sem migração de banco (a coluna `usuario.estado` existe desde a `V2`) e sem mudança no realm, nas variáveis ou no Compose.
- Reverter: remover o controlador e a página; o componente de token não muda comportamento observável.
