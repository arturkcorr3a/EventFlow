# spa-base Specification

## Purpose

Define a estrutura de navegação da SPA do EventFlow (rotas, layout comum e cliente HTTP para o API Gateway), sobre a qual as telas de cada perfil de usuário são construídas.

## Requirements

### Requirement: Rotas iniciais
A SPA DEVE (MUST) oferecer as rotas `/` (catálogo), `/eventos/:eventoId`, `/login`, `/auth/callback`, `/perfil`, `/reservas/:reservaId`, `/meus-ingressos`, `/organizador`, `/operador` e `/admin`, cada uma exibindo uma página identificada pelo seu título. As páginas podem ser provisórias até a história que as implementa.

#### Scenario: Acesso direto a uma rota
- **QUANDO** o usuário abre `/meus-ingressos` diretamente na barra de endereço
- **ENTÃO** a SPA exibe a página "Meus ingressos"

#### Scenario: Rota com parâmetro
- **QUANDO** o usuário abre `/eventos/42`
- **ENTÃO** a SPA exibe a página do evento com acesso ao identificador `42`

#### Scenario: Rota de perfil
- **QUANDO** o usuário abre `/perfil` diretamente na barra de endereço
- **ENTÃO** a SPA exibe a página "Meu perfil"

#### Scenario: Rota da reserva
- **QUANDO** o usuário abre `/reservas/abc` diretamente na barra de endereço
- **ENTÃO** a SPA exibe a página "Sua reserva"

### Requirement: Rota inexistente na SPA
A SPA DEVE (MUST) exibir uma página "Página não encontrada", dentro do layout comum e com link para o catálogo, quando o caminho não corresponder a nenhuma rota.

#### Scenario: Caminho desconhecido
- **QUANDO** o usuário abre `/caminho-que-nao-existe`
- **ENTÃO** a SPA exibe "Página não encontrada" com o cabeçalho do layout comum
- **E** a página tem um link para `/`

### Requirement: Layout comum
A SPA DEVE (MUST) renderizar todas as páginas dentro de um layout comum com cabeçalho contendo o nome EventFlow e só os links de navegação que os papéis do usuário permitem usar. O último link é "Entrar" (para `/login`) sem usuário autenticado e o nome do usuário (para `/perfil`) com ele, seguido do botão "Sair". A troca de página por esses links NÃO DEVE recarregar o documento.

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

### Requirement: Cliente HTTP para o gateway
A SPA DEVE (MUST) fazer suas chamadas de API por um cliente HTTP único que prefixa os caminhos com a URL base do gateway definida na configuração de build, envia e recebe JSON e aceita cabeçalhos adicionais por chamada, como `Authorization` e `Idempotency-Key`.

#### Scenario: URL base aplicada
- **QUANDO** a URL base configurada é `http://localhost:8080` e o código chama o cliente com o caminho `/api/inventario/eventos`
- **ENTÃO** a requisição é enviada para `http://localhost:8080/api/inventario/eventos` com `Accept: application/json`

#### Scenario: Corpo JSON e cabeçalhos adicionais
- **QUANDO** o código chama o cliente com `POST`, um objeto como corpo e o cabeçalho `Idempotency-Key`
- **ENTÃO** a requisição leva o objeto serializado em JSON, `Content-Type: application/json` e o cabeçalho `Idempotency-Key`

#### Scenario: Resposta de sucesso
- **QUANDO** o gateway responde `200` com um corpo JSON
- **ENTÃO** o cliente devolve ao chamador o corpo já convertido em objeto

### Requirement: Erros do cliente HTTP
O cliente HTTP DEVE (MUST) transformar respostas fora da faixa 2xx em um erro que expõe o status e o corpo da resposta, e falhas de rede em um erro distinto, sem status HTTP, para que as telas tratem cada caso.

#### Scenario: Resposta de erro do gateway
- **QUANDO** o gateway responde `409` com corpo JSON `{"mensagem": "Assento indisponível"}`
- **ENTÃO** o cliente lança um erro de API com status `409` e o corpo recebido

#### Scenario: Falha de rede
- **QUANDO** a requisição não chega ao gateway por falha de rede
- **ENTÃO** o cliente lança um erro de rede, distinguível do erro de API e sem status HTTP

### Requirement: Página de perfil
A página `/perfil` DEVE (MUST) buscar o perfil em `GET /api/iam/me`, enviando o access token no cabeçalho `Authorization`, e exibir nome, e-mail, papéis e data de criação da conta. Sem usuário autenticado, a página não chama a API e oferece o login. Se a chamada falhar, a página exibe uma mensagem de erro.

#### Scenario: Usuário autenticado abre o perfil
- **QUANDO** um usuário autenticado abre `/perfil`
- **ENTÃO** a SPA chama `GET /api/iam/me` com `Authorization: Bearer <access token>`
- **E** exibe o nome, o e-mail, os papéis e a data de criação devolvidos

#### Scenario: Perfil sem usuário autenticado
- **QUANDO** um usuário não autenticado abre `/perfil`
- **ENTÃO** a SPA não chama a API
- **E** exibe um convite para entrar com o botão "Entrar"

#### Scenario: Falha ao buscar o perfil
- **QUANDO** um usuário autenticado abre `/perfil` e a chamada a `GET /api/iam/me` falha
- **ENTÃO** a página exibe "Não foi possível carregar o perfil."

### Requirement: Contagem regressiva da reserva
A SPA DEVE (MUST) mostrar na página `/reservas/:reservaId` os lugares, o valor total e o tempo restante da reserva em `mm:ss`, calculado a partir de `expiraEm` e atualizado a cada segundo, e mostrar "Reserva expirada. Os lugares voltaram à venda." quando o tempo chega a zero ou a reserva já está `EXPIRADA`. Sem sessão, a página convida a entrar sem chamar a API.

#### Scenario: Tempo restante
- **QUANDO** o cliente abre a página de uma reserva `ATIVA` que expira em 9 minutos e 5 segundos
- **ENTÃO** a página mostra `09:05`
- **E** um segundo depois mostra `09:04`

#### Scenario: Prazo esgotado na tela
- **QUANDO** o tempo restante chega a zero com a página aberta
- **ENTÃO** a página mostra "Reserva expirada. Os lugares voltaram à venda."

#### Scenario: Reserva já expirada
- **QUANDO** o cliente abre a página de uma reserva `EXPIRADA`
- **ENTÃO** a página mostra "Reserva expirada. Os lugares voltaram à venda." sem contagem

#### Scenario: Sem sessão
- **QUANDO** um visitante sem sessão abre a página de uma reserva
- **ENTÃO** a página mostra o convite para entrar e não chama a API

### Requirement: Desistir da reserva
A SPA DEVE (MUST) oferecer na página `/reservas/:reservaId`, enquanto a reserva está `ATIVA` e no prazo, o botão "Desistir da reserva", que chama `POST /api/inventario/reservas/{id}/cancelamento` com o access token. Em sucesso, a página mostra "Reserva cancelada. Os lugares voltaram à venda." sem contagem nem botão; em falha, mostra "Não foi possível cancelar a reserva." e mantém a reserva na tela.

#### Scenario: Cliente desiste
- **QUANDO** o cliente clica em "Desistir da reserva" numa reserva `ATIVA`
- **ENTÃO** a SPA chama a rota de cancelamento com `Authorization: Bearer`
- **E** mostra "Reserva cancelada. Os lugares voltaram à venda."

#### Scenario: Falha no cancelamento
- **QUANDO** a rota de cancelamento responde com erro
- **ENTÃO** a SPA mostra "Não foi possível cancelar a reserva."

#### Scenario: Reserva encerrada não tem botão
- **QUANDO** a reserva está `EXPIRADA` ou `CANCELADA`, ou o prazo chegou a zero na tela
- **ENTÃO** a página não mostra o botão "Desistir da reserva"
