# auditoria-credenciais Specification

## Purpose
Define a trilha de auditoria de credenciais do EventFlow: os eventos de login, falha de login, logout, troca de senha, alteração de papel e bloqueio, importados do provedor de identidade para o `iam_db` em registros somente inclusão, e a consulta filtrada desses registros pelo Admin na API e na SPA.

## Requirements

### Requirement: Registro de login e de falha de login
O IAM DEVE (MUST) registrar em `AUDITORIA_CREDENCIAL` cada login concluído (`LOGIN`) e cada tentativa recusada (`FALHA_LOGIN`) no provedor de identidade, com a conta, o e-mail informado, o IP de origem e a data e hora do evento. Uma falha com e-mail sem conta é registrada sem usuário, com o e-mail em `detalhes`.

#### Scenario: Login concluído
- **QUANDO** um usuário conclui o login no formulário do provedor de identidade
- **ENTÃO** existe um registro `LOGIN` com o identificador da conta, o e-mail, o IP de origem e o instante do login

#### Scenario: Senha incorreta
- **QUANDO** alguém tenta entrar com o e-mail de uma conta e uma senha incorreta
- **ENTÃO** existe um registro `FALHA_LOGIN` com o identificador dessa conta, o e-mail e o IP de origem

#### Scenario: E-mail sem conta
- **QUANDO** alguém tenta entrar com um e-mail que não tem conta
- **ENTÃO** existe um registro `FALHA_LOGIN` sem usuário, com o e-mail informado em `detalhes`

### Requirement: Registro de logout
O IAM DEVE (MUST) registrar como `LOGOUT` cada sessão encerrada no provedor de identidade, inclusive pelo logout da SPA (`DELETE /api/iam/sessao`), com a conta e a data e hora.

#### Scenario: Usuário sai pela SPA
- **QUANDO** um usuário com sessão ativa faz logout por `DELETE /api/iam/sessao`
- **ENTÃO** existe um registro `LOGOUT` com o identificador da conta desse usuário

### Requirement: Registro de troca de senha
O IAM DEVE (MUST) registrar como `TROCA_SENHA` cada troca de senha, seja feita pelo próprio usuário nas páginas do provedor de identidade, seja redefinida por um administrador, indicando a origem em `detalhes`.

#### Scenario: Usuário troca a própria senha
- **QUANDO** um usuário define uma nova senha no formulário do provedor de identidade
- **ENTÃO** existe um registro `TROCA_SENHA` da conta, com origem `USUARIO`

#### Scenario: Administrador redefine a senha
- **QUANDO** um administrador redefine a senha de uma conta pela API de administração do provedor
- **ENTÃO** existe um registro `TROCA_SENHA` da conta, com origem `ADMIN` e o autor da ação em `detalhes`

### Requirement: Registro de alteração de papel
O IAM DEVE (MUST) registrar como `ALTERACAO_PAPEL` cada atribuição ou remoção de papéis de uma conta no provedor de identidade, com a operação, os papéis afetados e o autor da ação em `detalhes`, qualquer que seja a parte do sistema que fez a alteração.

#### Scenario: Papel atribuído
- **QUANDO** o papel `ORGANIZADOR` é atribuído a uma conta
- **ENTÃO** existe um registro `ALTERACAO_PAPEL` da conta, com operação `ATRIBUICAO` e papéis `["ORGANIZADOR"]`

#### Scenario: Papel removido
- **QUANDO** o papel `ORGANIZADOR` é removido de uma conta
- **ENTÃO** existe um registro `ALTERACAO_PAPEL` da conta, com operação `REMOCAO` e papéis `["ORGANIZADOR"]`

### Requirement: Registro de bloqueio
O IAM DEVE (MUST) registrar como `BLOQUEIO` cada conta desabilitada no provedor de identidade, por um administrador ou pela proteção contra força bruta, com o motivo em `detalhes`. Reabilitar uma conta ou alterar outros dados dela não gera registro.

#### Scenario: Administrador desabilita a conta
- **QUANDO** um administrador desabilita uma conta ativa
- **ENTÃO** existe um registro `BLOQUEIO` da conta, com motivo `ADMIN` e o autor da ação

#### Scenario: Bloqueio por força bruta
- **QUANDO** uma conta acumula falhas de login suficientes para a proteção contra força bruta travá-la
- **ENTÃO** existe um registro `BLOQUEIO` da conta, com motivo `FORCA_BRUTA`

#### Scenario: Conta reabilitada
- **QUANDO** um administrador reabilita uma conta desabilitada
- **ENTÃO** nenhum registro novo de `BLOQUEIO` é criado

### Requirement: Importação contínua e sem duplicatas
O IAM DEVE (MUST) importar os eventos do provedor de identidade periodicamente, sem ação do Admin, a partir de um cursor de leitura persistido. Cada evento do provedor gera no máximo um registro, mesmo que seja lido mais de uma vez, e uma indisponibilidade do provedor não perde eventos.

#### Scenario: Evento lido duas vezes
- **QUANDO** a importação lê de novo um evento do provedor que já foi registrado
- **ENTÃO** continua existindo um único registro para esse evento

#### Scenario: Reinício do serviço
- **QUANDO** o IAM reinicia depois de já ter importado eventos
- **ENTÃO** a importação continua a partir do cursor gravado, sem duplicar os registros anteriores

#### Scenario: Provedor indisponível
- **QUANDO** o provedor de identidade não responde durante um ciclo de importação
- **ENTÃO** o cursor não avança
- **E** os eventos ocorridos nesse intervalo são registrados no primeiro ciclo depois que o provedor volta

### Requirement: Registros somente inclusão
O banco do IAM DEVE (MUST) recusar qualquer alteração ou remoção de registros de `AUDITORIA_CREDENCIAL`, inclusive quando a instrução vem do próprio usuário de banco do serviço.

#### Scenario: Tentativa de alterar um registro
- **QUANDO** uma instrução `UPDATE` é executada sobre `auditoria_credencial`
- **ENTÃO** o banco recusa a instrução com erro
- **E** o registro continua igual

#### Scenario: Tentativa de apagar registros
- **QUANDO** uma instrução `DELETE` ou `TRUNCATE` é executada sobre `auditoria_credencial`
- **ENTÃO** o banco recusa a instrução com erro
- **E** os registros continuam lá

### Requirement: Consulta paginada da auditoria
O IAM DEVE (MUST) expor `GET /api/iam/admin/auditoria`, que devolve `200` com uma página de registros (`itens`, `total`, `page`, `size`, `totalPages`), do mais recente para o mais antigo. Cada item traz `id`, `tipo`, `ocorridoEm`, `ip`, `usuarioId`, `keycloakId`, `email` e `detalhes`. A página padrão é `0`, com `20` itens, e o tamanho máximo é `100`.

#### Scenario: Consulta sem filtros
- **QUANDO** o Admin chama `GET /api/iam/admin/auditoria` sem parâmetros
- **ENTÃO** o IAM responde `200` com os registros mais recentes primeiro, no máximo 20 itens, e o `total` de registros

#### Scenario: Segunda página
- **QUANDO** o Admin pede `page=1` com `size=2` e existem 3 registros
- **ENTÃO** a resposta traz 1 item, `total` 3 e `totalPages` 2

#### Scenario: Parâmetros de página inválidos
- **QUANDO** o Admin pede `size=0`, `size` acima de 100 ou `page` negativa
- **ENTÃO** o IAM responde `400`

### Requirement: Filtro por usuário
A consulta DEVE (MUST) aceitar o parâmetro `usuario`, com o e-mail ou o identificador de uma conta. Pelo e-mail, sem diferenciar maiúsculas, a resposta traz os registros da conta com esse e-mail e as falhas de login com esse e-mail sem conta. Pelo identificador, aceita tanto o `id` do perfil quanto o da conta no provedor.

#### Scenario: Filtro por e-mail
- **QUANDO** o Admin filtra pelo e-mail de uma conta que tem registros de login, alteração de papel e bloqueio
- **ENTÃO** a resposta traz todos esses registros e nenhum registro de outras contas

#### Scenario: Filtro pelo e-mail de uma tentativa sem conta
- **QUANDO** o Admin filtra por um e-mail que não tem conta e que foi usado numa tentativa de login
- **ENTÃO** a resposta traz o registro `FALHA_LOGIN` dessa tentativa

#### Scenario: Filtro pelo identificador da conta
- **QUANDO** o Admin filtra pelo identificador da conta no provedor de identidade
- **ENTÃO** a resposta traz apenas os registros dessa conta

### Requirement: Filtro por tipo e período
A consulta DEVE (MUST) aceitar o parâmetro `tipo` (um dos seis tipos) e o período `de` (inclusivo) e `ate` (exclusivo), instantes ISO-8601 com fuso. Os filtros se combinam entre si e com o filtro por usuário. Um tipo desconhecido, uma data mal formada ou `de` posterior a `ate` resultam em `400`.

#### Scenario: Filtro por tipo
- **QUANDO** o Admin filtra por `tipo=FALHA_LOGIN`
- **ENTÃO** todos os itens da resposta têm o tipo `FALHA_LOGIN`

#### Scenario: Filtro por período
- **QUANDO** o Admin filtra com `de` e `ate`
- **ENTÃO** a resposta traz apenas registros com `ocorridoEm` maior ou igual a `de` e menor que `ate`

#### Scenario: Filtros inválidos
- **QUANDO** o Admin envia um `tipo` desconhecido, uma data mal formada ou `de` posterior a `ate`
- **ENTÃO** o IAM responde `400`

### Requirement: Consulta restrita ao Admin
A consulta da auditoria DEVE (MUST) exigir um access token válido com o papel `ADMIN`: sem token, a resposta é `401`; com token sem o papel, `403`.

#### Scenario: Sem token
- **QUANDO** alguém chama `GET /api/iam/admin/auditoria` sem `Authorization`
- **ENTÃO** o IAM responde `401`

#### Scenario: Usuário sem o papel Admin
- **QUANDO** um usuário com apenas o papel `CLIENTE` chama `GET /api/iam/admin/auditoria`
- **ENTÃO** o IAM responde `403`

### Requirement: Página de auditoria na SPA
A SPA DEVE (MUST) oferecer a página `/admin/auditoria`, com filtros de usuário, tipo e período (datas de início e fim, inclusivas, no fuso do navegador) e uma tabela paginada com data e hora, tipo, usuário, IP e detalhes. Sem sessão, convida a entrar; com `403` da API, informa que o acesso é restrito ao Admin.

#### Scenario: Admin abre a página
- **QUANDO** um Admin autenticado abre `/admin/auditoria`
- **ENTÃO** a SPA chama `GET /api/iam/admin/auditoria` com o access token
- **E** exibe os registros numa tabela, com o tipo em português

#### Scenario: Admin aplica filtros
- **QUANDO** o Admin informa usuário, tipo e período e escolhe "Filtrar"
- **ENTÃO** a SPA repete a consulta com `usuario`, `tipo`, `de` e `ate` e volta para a primeira página

#### Scenario: Navegação entre páginas
- **QUANDO** a resposta tem mais de uma página e o Admin escolhe "Próxima"
- **ENTÃO** a SPA pede a página seguinte com os mesmos filtros

#### Scenario: Usuário sem o papel Admin
- **QUANDO** a API responde `403` à consulta
- **ENTÃO** a página exibe a mensagem "Acesso restrito a administradores."

#### Scenario: Visitante sem sessão
- **QUANDO** um visitante sem sessão abre `/admin/auditoria`
- **ENTÃO** a página oferece "Entrar" e não chama a API
