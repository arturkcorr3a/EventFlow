# gestao-organizadores Specification

## Purpose
Define o credenciamento das produtoras como organizadores: a solicitação feita pelo próprio usuário, a validação e a unicidade do CNPJ, a aprovação e a suspensão pelo Admin, a sincronização do papel `ORGANIZADOR` no provedor de identidade e as telas da SPA para a produtora e para o Admin.

## Requirements

### Requirement: Solicitação de credenciamento
O IAM DEVE (MUST) expor `POST /api/iam/organizadores`, em que o usuário autenticado envia `razaoSocial`, `cnpj` e `contato` e recebe `201` com a solicitação no estado `PENDENTE`, ligada ao seu `USUARIO` (criado a partir do token se ainda não existir), com `solicitadoEm` preenchido e `decididoEm` vazio. A solicitação não atribui papel nenhum.

#### Scenario: Produtora solicita o credenciamento
- **QUANDO** um usuário com o papel `CLIENTE` envia razão social, um CNPJ válido e contato
- **ENTÃO** o IAM responde `201` com `estado` `PENDENTE`, `solicitadoEm` preenchido e `decididoEm` nulo
- **E** o `iam_db` passa a ter um `ORGANIZADOR` com `usuario_id` do usuário do token
- **E** o usuário continua sem o papel `ORGANIZADOR` no provedor de identidade

#### Scenario: Campos obrigatórios ausentes
- **QUANDO** a solicitação chega sem razão social ou sem contato, ou com algum deles só com espaços ou com mais de 200 caracteres
- **ENTÃO** o IAM responde `400` com `codigo` `SOLICITACAO_INVALIDA` e a lista `campos` com os nomes dos campos inválidos
- **E** nada é gravado

#### Scenario: Segunda solicitação do mesmo usuário
- **QUANDO** um usuário que já tem uma solicitação, em qualquer estado, envia outra
- **ENTÃO** o IAM responde `409` com `codigo` `SOLICITACAO_EXISTENTE`
- **E** a solicitação existente não muda

#### Scenario: Solicitação sem token
- **QUANDO** `POST /api/iam/organizadores` é chamado sem access token válido
- **ENTÃO** o IAM responde `401` e nada é gravado

### Requirement: Validação do CNPJ
O IAM DEVE (MUST) aceitar o CNPJ com ou sem máscara (pontos, barra, hífen e espaços), em letras maiúsculas ou minúsculas, e validá-lo: 12 caracteres alfanuméricos seguidos de 2 dígitos verificadores calculados pelo módulo 11 da Receita Federal, sem todos os caracteres iguais. O CNPJ é guardado e devolvido só com os 14 caracteres, em maiúsculas. Um CNPJ inválido responde `400` com `codigo` `CNPJ_INVALIDO`.

#### Scenario: CNPJ com máscara
- **QUANDO** a solicitação traz o CNPJ `11.222.333/0001-81`
- **ENTÃO** o IAM responde `201` com `cnpj` igual a `11222333000181`

#### Scenario: Dígito verificador errado
- **QUANDO** a solicitação traz o CNPJ `11.222.333/0001-82`
- **ENTÃO** o IAM responde `400` com `codigo` `CNPJ_INVALIDO`
- **E** nada é gravado

#### Scenario: Todos os dígitos iguais ou tamanho errado
- **QUANDO** a solicitação traz `00.000.000/0000-00`, um CNPJ com 13 caracteres ou com caracteres fora de letras e dígitos
- **ENTÃO** o IAM responde `400` com `codigo` `CNPJ_INVALIDO`

#### Scenario: CNPJ alfanumérico
- **QUANDO** a solicitação traz o CNPJ alfanumérico válido `12.abc.345/01de-35`
- **ENTÃO** o IAM responde `201` com `cnpj` igual a `12ABC34501DE35`

### Requirement: CNPJ sem repetição
O IAM DEVE (MUST) recusar uma solicitação cujo CNPJ, depois de normalizado, já pertença a outra solicitação em qualquer estado, respondendo `409` com `codigo` `CNPJ_DUPLICADO`. A regra vale também para duas solicitações simultâneas com o mesmo CNPJ: só uma é gravada.

#### Scenario: CNPJ já cadastrado com outra máscara
- **QUANDO** existe uma solicitação com o CNPJ `11222333000181` e outro usuário solicita com `11.222.333/0001-81`
- **ENTÃO** o IAM responde `409` com `codigo` `CNPJ_DUPLICADO`
- **E** continua existindo uma única solicitação com esse CNPJ

### Requirement: Consulta da própria solicitação
O IAM DEVE (MUST) expor `GET /api/iam/organizadores/me`, que devolve `200` com a solicitação do usuário autenticado (`id`, `razaoSocial`, `cnpj`, `contato`, `estado`, `solicitadoEm`, `decididoEm`) ou `404` com `codigo` `SOLICITACAO_NAO_ENCONTRADA` quando ele não tem nenhuma.

#### Scenario: Usuário com solicitação
- **QUANDO** um usuário que solicitou o credenciamento chama `GET /api/iam/organizadores/me`
- **ENTÃO** o IAM responde `200` com os dados e o estado atual da sua solicitação

#### Scenario: Usuário sem solicitação
- **QUANDO** um usuário que nunca solicitou chama `GET /api/iam/organizadores/me`
- **ENTÃO** o IAM responde `404` com `codigo` `SOLICITACAO_NAO_ENCONTRADA`

### Requirement: Administração restrita ao Admin
O IAM DEVE (MUST) responder `401` a toda chamada a `/api/iam/admin/organizadores/**` sem access token válido e `403` a quem tem token válido sem o papel `ADMIN` (lido de `realm_access.roles`), sem alterar nada. Os papéis `ORGANIZADOR`, `OPERADOR` e `CLIENTE` não substituem `ADMIN`.

#### Scenario: Não-admin tenta aprovar
- **QUANDO** um usuário com os papéis `CLIENTE` e `ORGANIZADOR` chama `POST /api/iam/admin/organizadores/{id}/aprovar`
- **ENTÃO** o IAM responde `403`
- **E** o estado da solicitação e os papéis no provedor de identidade não mudam

#### Scenario: Não-admin tenta listar
- **QUANDO** um usuário sem o papel `ADMIN` chama `GET /api/iam/admin/organizadores`
- **ENTÃO** o IAM responde `403`

#### Scenario: Sem token
- **QUANDO** `GET /api/iam/admin/organizadores` é chamado sem o cabeçalho `Authorization`
- **ENTÃO** o IAM responde `401`

### Requirement: Listagem de solicitações para o Admin
O IAM DEVE (MUST) expor `GET /api/iam/admin/organizadores`, paginado por `page` (a partir de 0, padrão 0) e `size` (1 a 100, padrão 20), com filtro opcional `estado` (`PENDENTE`, `APROVADO` ou `SUSPENSO`), ordenado da solicitação mais antiga para a mais nova. Cada item traz os dados da solicitação e o nome e o e-mail do responsável. Parâmetros fora desses valores respondem `400`.

#### Scenario: Admin filtra as pendentes
- **QUANDO** existem solicitações nos três estados e o Admin chama `GET /api/iam/admin/organizadores?estado=PENDENTE`
- **ENTÃO** o IAM responde `200` só com as solicitações `PENDENTE`, da mais antiga para a mais nova
- **E** cada item traz `responsavel` com o nome e o e-mail do usuário que solicitou

#### Scenario: Paginação
- **QUANDO** existem 3 solicitações e o Admin chama `GET /api/iam/admin/organizadores?page=1&size=2`
- **ENTÃO** a resposta traz 1 item, `total` 3, `page` 1, `size` 2 e `totalPages` 2

#### Scenario: Estado ou página inválidos
- **QUANDO** o Admin chama a listagem com `estado=ATIVO`, `page=-1` ou `size=0`
- **ENTÃO** o IAM responde `400` com `codigo` `REQUISICAO_INVALIDA`

### Requirement: Aprovação atribui o papel Organizador
O IAM DEVE (MUST) expor `POST /api/iam/admin/organizadores/{id}/aprovar`, que leva uma solicitação `PENDENTE` ou `SUSPENSO` para `APROVADO`, registra `decididoEm` e atribui o papel `ORGANIZADOR` ao responsável no provedor de identidade, respondendo `200` com a solicitação atualizada. Aprovar uma já `APROVADO` responde `409` com `codigo` `TRANSICAO_INVALIDA`; um `id` inexistente responde `404` com `codigo` `SOLICITACAO_NAO_ENCONTRADA`.

#### Scenario: Admin aprova uma solicitação pendente
- **QUANDO** o Admin aprova uma solicitação `PENDENTE`
- **ENTÃO** o IAM responde `200` com `estado` `APROVADO` e `decididoEm` preenchido
- **E** o responsável passa a ter o papel `ORGANIZADOR` no provedor de identidade
- **E** o próximo access token emitido para ele traz `ORGANIZADOR` em `realm_access.roles`

#### Scenario: Admin reativa um organizador suspenso
- **QUANDO** o Admin aprova uma solicitação `SUSPENSO`
- **ENTÃO** o estado volta a `APROVADO`, `decididoEm` é atualizado e o papel `ORGANIZADOR` é atribuído de novo

#### Scenario: Aprovação repetida
- **QUANDO** o Admin aprova uma solicitação que já está `APROVADO`
- **ENTÃO** o IAM responde `409` com `codigo` `TRANSICAO_INVALIDA`
- **E** nada muda no banco nem no provedor de identidade

#### Scenario: Solicitação inexistente
- **QUANDO** o Admin aprova um `id` que não existe
- **ENTÃO** o IAM responde `404` com `codigo` `SOLICITACAO_NAO_ENCONTRADA`

### Requirement: Suspensão remove o papel Organizador
O IAM DEVE (MUST) expor `POST /api/iam/admin/organizadores/{id}/suspender`, que leva uma solicitação `PENDENTE` ou `APROVADO` para `SUSPENSO`, registra `decididoEm` e remove o papel `ORGANIZADOR` do responsável no provedor de identidade, respondendo `200` com a solicitação atualizada. Suspender uma já `SUSPENSO` responde `409` com `codigo` `TRANSICAO_INVALIDA`. A partir do próximo access token, o responsável não publica mais eventos.

#### Scenario: Admin suspende um organizador aprovado
- **QUANDO** o Admin suspende uma solicitação `APROVADO`
- **ENTÃO** o IAM responde `200` com `estado` `SUSPENSO` e `decididoEm` atualizado
- **E** o responsável deixa de ter o papel `ORGANIZADOR` no provedor de identidade
- **E** o próximo access token emitido para ele não traz `ORGANIZADOR`, de modo que o Inventário responde `403` às rotas de `/api/inventario/organizador/**`, inclusive à publicação de eventos

#### Scenario: Admin suspende uma solicitação pendente
- **QUANDO** o Admin suspende uma solicitação `PENDENTE`
- **ENTÃO** o estado passa a `SUSPENSO` e o responsável continua sem o papel `ORGANIZADOR`

#### Scenario: Suspensão repetida
- **QUANDO** o Admin suspende uma solicitação que já está `SUSPENSO`
- **ENTÃO** o IAM responde `409` com `codigo` `TRANSICAO_INVALIDA`

### Requirement: Estado e papel mudam juntos
O IAM DEVE (MUST) manter o estado da solicitação e o papel `ORGANIZADOR` no provedor de identidade coerentes: se o provedor estiver indisponível ou recusar a alteração do papel, responde `503` com `codigo` `PROVEDOR_INDISPONIVEL` e o estado não muda; se a gravação do estado falhar depois de o papel mudar, a mudança do papel é desfeita.

#### Scenario: Provedor de identidade fora do ar
- **QUANDO** o Admin aprova uma solicitação `PENDENTE` e o provedor de identidade não responde
- **ENTÃO** o IAM responde `503` com `codigo` `PROVEDOR_INDISPONIVEL`
- **E** a solicitação continua `PENDENTE`

#### Scenario: Falha ao gravar depois de alterar o papel
- **QUANDO** o papel `ORGANIZADOR` é atribuído no provedor de identidade, mas a gravação do novo estado falha (por exemplo, porque outra decisão sobre a mesma solicitação foi gravada antes)
- **ENTÃO** o IAM remove o papel que acabou de atribuir
- **E** o estado gravado é o da decisão que venceu

### Requirement: Página de credenciamento na SPA
A SPA DEVE (MUST) ter a página `/credenciamento`. Sem sessão, convida a entrar e não chama a API. Com sessão, consulta a solicitação do usuário: sem solicitação, mostra o formulário com razão social, CNPJ e contato; com solicitação, mostra a razão social, o CNPJ e a situação ("Em análise", "Aprovada" ou "Suspensa"). Erros de validação, CNPJ inválido e CNPJ repetido aparecem em mensagens próprias.

#### Scenario: Produtora envia a solicitação
- **QUANDO** um usuário autenticado sem solicitação preenche razão social, CNPJ e contato e envia o formulário
- **ENTÃO** a SPA chama `POST /api/iam/organizadores` com o access token e os três campos
- **E** passa a mostrar a situação "Em análise"

#### Scenario: Usuário com solicitação aprovada
- **QUANDO** um usuário cuja solicitação está `APROVADO` abre `/credenciamento`
- **ENTÃO** a SPA mostra a situação "Aprovada" e não mostra o formulário

#### Scenario: CNPJ inválido ou repetido
- **QUANDO** a API responde `400` com `codigo` `CNPJ_INVALIDO` ou `409` com `codigo` `CNPJ_DUPLICADO`
- **ENTÃO** a SPA mostra "CNPJ inválido. Confira os dígitos." ou "Este CNPJ já tem uma solicitação de credenciamento." e mantém o formulário preenchido

#### Scenario: Sem sessão
- **QUANDO** um visitante sem sessão abre `/credenciamento`
- **ENTÃO** a SPA mostra o botão "Entrar" e não chama a API

### Requirement: Link para o credenciamento no perfil
A página "Meu perfil" DEVE (MUST) mostrar, para o usuário autenticado, um link "Credenciamento de organizador" para `/credenciamento`.

#### Scenario: Link no perfil
- **QUANDO** um usuário autenticado abre `/perfil`
- **ENTÃO** a página mostra o link "Credenciamento de organizador" apontando para `/credenciamento`

### Requirement: Página de gestão de organizadores na SPA
A SPA DEVE (MUST) ter a página `/admin/organizadores`, que lista as solicitações paginadas com razão social, CNPJ, responsável, data da solicitação e situação, com filtro por estado (padrão: pendentes) e os botões "Aprovar" (pendentes e suspensas) e "Suspender" (pendentes e aprovadas). Depois de uma ação, a lista é recarregada. Em `403`, mostra "Acesso negado: esta página é exclusiva de administradores." sem depender dos papéis lidos pela SPA.

#### Scenario: Admin aprova pela lista
- **QUANDO** o Admin abre `/admin/organizadores` e clica em "Aprovar" numa solicitação pendente
- **ENTÃO** a SPA chama `POST /api/iam/admin/organizadores/{id}/aprovar` com o access token
- **E** recarrega a lista

#### Scenario: Filtro por estado
- **QUANDO** o Admin escolhe "Suspensas" no filtro
- **ENTÃO** a SPA chama a listagem com `estado=SUSPENSO`

#### Scenario: Usuário sem o papel Admin
- **QUANDO** a listagem responde `403`
- **ENTÃO** a SPA mostra "Acesso negado: esta página é exclusiva de administradores." e nenhuma ação

#### Scenario: Falha ao decidir
- **QUANDO** a API responde `503` ou `409` a uma aprovação ou suspensão
- **ENTÃO** a SPA mostra uma mensagem de erro e mantém a lista
