# autorizacao-rbac Specification

## Purpose
Define quem pode chamar cada rota do EventFlow: a validação do JWT do Keycloak nos serviços e no API Gateway, a matriz papel × rota com respostas `401` e `403`, a propriedade dos recursos do Organizador e o controle de acesso por papel na SPA.

## Requirements

### Requirement: Validação do JWT em todos os serviços
Os serviços IAM, Inventário, Checkout, Emissão e Telemetria DEVEM (MUST) validar o access token de cada requisição pelas chaves públicas (JWKS) do realm `eventflow`, conferindo assinatura, emissor e expiração. Em rota que não é pública, uma requisição sem token ou com token rejeitado DEVE receber `401`, sem efeito nenhum.

#### Scenario: Sem token
- **QUANDO** uma rota não pública de qualquer um dos cinco serviços é chamada sem o cabeçalho `Authorization`
- **ENTÃO** o serviço responde `401`

#### Scenario: Token expirado
- **QUANDO** a chamada traz um token do realm cuja expiração já passou
- **ENTÃO** o serviço responde `401`

#### Scenario: Token assinado por outra chave
- **QUANDO** a chamada traz um token com o emissor do realm, mas assinado por uma chave que não está no JWKS
- **ENTÃO** o serviço responde `401`

#### Scenario: Token de outro emissor
- **QUANDO** a chamada traz um token assinado pela chave do realm, mas com outro emissor (`iss`)
- **ENTÃO** o serviço responde `401`

### Requirement: Papéis lidos do token
Cada serviço DEVE (MUST) tomar como papéis do chamador exatamente os valores de `realm_access.roles` do access token. Um token sem essa claim não tem papel nenhum, e os papéis técnicos do provedor (como `offline_access`) não dão acesso a nenhuma rota restrita.

#### Scenario: Token sem papéis
- **QUANDO** um token válido sem `realm_access` chama uma rota que exige papel
- **ENTÃO** o serviço responde `403`

### Requirement: Rotas de Admin exigem ADMIN
Em todos os serviços, as rotas sob `/api/<servico>/admin/` DEVEM (MUST) responder `403` a um token válido que não tenha o papel `ADMIN`, sem efeito nenhum. Nenhum outro papel substitui `ADMIN`.

#### Scenario: Cliente chama rota de administração do IAM
- **QUANDO** um usuário com token válido e só o papel `CLIENTE` chama `GET /api/iam/admin/organizadores`
- **ENTÃO** o IAM responde `403`

#### Scenario: Organizador e Operador não são Admin
- **QUANDO** um usuário com os papéis `ORGANIZADOR` e `OPERADOR`, sem `ADMIN`, chama uma rota de `/api/<servico>/admin/` de qualquer serviço
- **ENTÃO** o serviço responde `403`

#### Scenario: Admin passa pela autorização
- **QUANDO** um usuário com o papel `ADMIN` chama uma rota de `/api/<servico>/admin/`
- **ENTÃO** a resposta não é `401` nem `403`

### Requirement: Rotas de Organizador e de Operador exigem o papel
No Inventário, no Checkout, na Emissão e na Telemetria, as rotas sob `/api/<servico>/organizador/` DEVEM (MUST) exigir o papel `ORGANIZADOR`, e as rotas sob `/api/<servico>/operador/` DEVEM exigir `OPERADOR`, respondendo `403` a um token válido sem o papel. `ADMIN` não substitui nenhum dos dois.

#### Scenario: Cliente tenta validar ingresso
- **QUANDO** um usuário com token válido e só o papel `CLIENTE` chama uma rota de `/api/emissao/operador/`
- **ENTÃO** a Emissão responde `403`

#### Scenario: Cliente tenta acessar o painel do Organizador
- **QUANDO** um usuário com token válido e só o papel `CLIENTE` chama uma rota de `/api/telemetria/organizador/`
- **ENTÃO** a Telemetria responde `403`

#### Scenario: Admin não substitui Operador
- **QUANDO** um usuário com o papel `ADMIN`, sem `OPERADOR`, chama uma rota de `/api/inventario/operador/`
- **ENTÃO** o Inventário responde `403`

#### Scenario: Operador passa pela autorização
- **QUANDO** um usuário com o papel `OPERADOR` chama uma rota de `/api/checkout/operador/`
- **ENTÃO** a resposta não é `401` nem `403`

### Requirement: Demais rotas exigem só um token válido
Fora dos prefixos de papel e das rotas públicas, toda rota de `/api/<servico>/` DEVE (MUST) aceitar um token válido de qualquer papel e responder `401` sem token.

#### Scenario: Cliente chama rota sem prefixo de papel
- **QUANDO** um usuário com token válido e só o papel `CLIENTE` chama `GET /api/checkout/pedidos`
- **ENTÃO** a resposta não é `401` nem `403`

### Requirement: Rotas públicas
As únicas rotas que DEVEM (MUST) aceitar chamadas sem token são `/actuator/health` de cada serviço, o catálogo (`/api/inventario/catalogo/**`) e as imagens (`/api/inventario/imagens/**`) do Inventário, as rotas de sessão do IAM (`/api/iam/sessao`, autenticadas pelo cookie de sessão), a coleta de navegação da Telemetria (`POST /api/telemetria/navegacao`) e o webhook de pagamento do Checkout (`POST /internal/webhooks/pagamentos`, autenticado por assinatura HMAC).

#### Scenario: Saúde sem token
- **QUANDO** `GET /actuator/health` é chamado sem token em qualquer serviço
- **ENTÃO** o serviço responde `200`

#### Scenario: Catálogo sem token
- **QUANDO** `GET /api/inventario/catalogo/eventos` é chamado sem token
- **ENTÃO** o Inventário responde `200`

#### Scenario: Coleta de navegação sem token
- **QUANDO** `POST /api/telemetria/navegacao` é chamado sem token na Telemetria com um lote válido
- **ENTÃO** a Telemetria responde `202`

#### Scenario: Webhook de pagamento sem token
- **QUANDO** `POST /internal/webhooks/pagamentos` é chamado sem token no Checkout com um corpo assinado com o segredo compartilhado
- **ENTÃO** o Checkout responde `200`
- **E** a mesma chamada sem assinatura válida responde `401`

#### Scenario: Webhook fora do API Gateway
- **QUANDO** `POST /internal/webhooks/pagamentos` é chamado no API Gateway
- **ENTÃO** o gateway não o encaminha ao Checkout, porque só roteia `/api/**` e `/ws/**`

### Requirement: Organizador só altera os próprios eventos
O Inventário DEVE (MUST) responder `404`, igual à resposta de um evento inexistente e sem alterar nada, quando um Organizador chama uma rota de escrita de um evento cujo `organizadorUsuarioId` é outro: editar, publicar, encerrar, cancelar, enviar imagem, definir o mapa e criar, alterar ou remover lote.

#### Scenario: Outro Organizador tenta alterar o evento e o que depende dele
- **QUANDO** um Organizador chama cada rota de escrita de `/api/inventario/organizador/eventos/{id}` (inclusive `/publicar`, `/encerrar`, `/cancelar`, `/imagem`, `/mapa` e `/lotes`) para um evento de outro Organizador
- **ENTÃO** cada chamada responde `404`
- **E** o evento, o mapa e os lotes continuam como estavam

### Requirement: Validação do JWT no gateway
O API Gateway DEVE (MUST) validar, antes de encaminhar, toda requisição que traga `Authorization: Bearer`, conferindo assinatura (JWKS), emissor e expiração. Token rejeitado recebe `401` e não chega ao serviço. Requisição sem token é encaminhada, e o serviço decide. O gateway não aplica regras de papel.

#### Scenario: Token válido encaminhado
- **QUANDO** a SPA chama `GET /api/checkout/pedidos` no gateway com um token válido do realm
- **ENTÃO** o Checkout recebe a requisição com o mesmo cabeçalho `Authorization`

#### Scenario: Token rejeitado na borda
- **QUANDO** a SPA chama uma rota de qualquer serviço no gateway com um token expirado, assinado por outra chave ou de outro emissor
- **ENTÃO** o gateway responde `401`
- **E** nenhum serviço recebe a requisição

#### Scenario: Sem token, o serviço decide
- **QUANDO** a SPA chama `GET /api/inventario/catalogo/eventos` no gateway sem `Authorization`
- **ENTÃO** o Inventário recebe a requisição

### Requirement: Sessão do IAM sem validação no gateway
O gateway NÃO DEVE (MUST NOT) validar o token nas rotas de sessão do IAM (`/api/iam/sessao` e abaixo), que são chamadas justamente quando o access token venceu e se autenticam pelo cookie.

#### Scenario: Renovação com token vencido no cabeçalho
- **QUANDO** a SPA chama `POST /api/iam/sessao/renovacao` no gateway com um access token expirado no `Authorization`
- **ENTÃO** o IAM recebe a requisição

### Requirement: 401 do gateway legível pela SPA
O `401` do gateway por token rejeitado DEVE (MUST) trazer `WWW-Authenticate: Bearer` e, para uma origem configurada no CORS, os mesmos cabeçalhos de CORS de uma resposta encaminhada, para que a SPA leia o status e renove a sessão.

#### Scenario: Token vencido vindo da SPA
- **QUANDO** um navegador na origem configurada chama o gateway com um token expirado
- **ENTÃO** a resposta é `401` com `Access-Control-Allow-Origin` igual à origem e `Access-Control-Allow-Credentials: true`

### Requirement: Chaves do provedor indisponíveis no gateway
Quando o gateway não conseguir obter o JWKS do provedor para validar um token, DEVE (MUST) responder `503` sem encaminhar a requisição e sem expor endereço interno nem stack trace.

#### Scenario: Keycloak fora do ar
- **QUANDO** o gateway recebe uma requisição com token e o endereço do JWKS não aceita conexões
- **ENTÃO** o gateway responde `503`
- **E** nenhum serviço recebe a requisição

### Requirement: Guarda de rotas por papel na SPA
A SPA DEVE (MUST) proteger por prefixo de caminho as páginas de papel, incluindo as que vierem a existir: `/admin` e abaixo exigem `ADMIN`, `/organizador` e abaixo exigem `ORGANIZADOR`, `/operador` e abaixo exigem `OPERADOR`. Sem sessão, a SPA mostra o convite para entrar; sem o papel, mostra "Acesso negado". Nos dois casos a página não é exibida e não chama a API.

#### Scenario: Visitante sem sessão abre página de papel
- **QUANDO** um usuário não autenticado abre `/organizador/eventos`
- **ENTÃO** a SPA exibe o botão "Entrar", que leva ao login com retorno para `/organizador/eventos`
- **E** não chama a API

#### Scenario: Cliente abre página de Organizador
- **QUANDO** um usuário autenticado só com o papel `CLIENTE` abre `/organizador/eventos`
- **ENTÃO** a SPA exibe "Acesso negado" com link para o catálogo
- **E** não exibe "Meus eventos" nem chama a API

#### Scenario: Rota nova sob um prefixo protegido
- **QUANDO** um usuário autenticado sem o papel `ADMIN` abre `/admin/organizadores`
- **ENTÃO** a SPA exibe "Acesso negado"

#### Scenario: Usuário com o papel
- **QUANDO** um usuário com o papel `OPERADOR` abre `/operador`
- **ENTÃO** a SPA exibe a página "Painel do operador"

#### Scenario: Prefixo parecido não é protegido
- **QUANDO** um usuário não autenticado abre `/organizadores-parceiros`
- **ENTÃO** a SPA não aplica a guarda e exibe "Página não encontrada"

### Requirement: Papéis do usuário na SPA
A SPA DEVE (MUST) ler os papéis do usuário autenticado de `realm_access.roles` do access token, considerando só os papéis da plataforma (`CLIENTE`, `ORGANIZADOR`, `OPERADOR`, `ADMIN`), e atualizá-los a cada novo access token. Um token sem papéis deixa o usuário sem nenhum.

#### Scenario: Papel atribuído aparece após a renovação
- **QUANDO** um usuário só com `CLIENTE` recebe o papel `ORGANIZADOR` no provedor e a sessão é renovada
- **ENTÃO** o cabeçalho passa a exibir o link "Organizador"

### Requirement: Hub de administração
A página `/admin` ("Administração") DEVE (MUST) oferecer links para as áreas de administração: "Organizadores" (`/admin/organizadores`), "Usuários" (`/admin/usuarios`) e "Auditoria de credenciais" (`/admin/auditoria`).

#### Scenario: Admin abre a administração
- **QUANDO** um usuário com o papel `ADMIN` abre `/admin`
- **ENTÃO** a página "Administração" exibe o link "Organizadores" para `/admin/organizadores`, o link "Usuários" para `/admin/usuarios` e o link "Auditoria de credenciais" para `/admin/auditoria`
