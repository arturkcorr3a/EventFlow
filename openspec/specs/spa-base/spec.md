# spa-base Specification

## Purpose

Define a estrutura de navegação da SPA do EventFlow (rotas, layout comum e cliente HTTP para o API Gateway), sobre a qual as telas de cada perfil de usuário são construídas.

## Requirements

### Requirement: Rotas iniciais
A SPA DEVE (MUST) oferecer as rotas `/` (catálogo), `/eventos/:eventoId`, `/login`, `/meus-ingressos`, `/organizador`, `/operador` e `/admin`, cada uma exibindo uma página identificada pelo seu título. As páginas podem ser provisórias até a história que as implementa.

#### Scenario: Acesso direto a uma rota
- **QUANDO** o usuário abre `/meus-ingressos` diretamente na barra de endereço
- **ENTÃO** a SPA exibe a página "Meus ingressos"

#### Scenario: Rota com parâmetro
- **QUANDO** o usuário abre `/eventos/42`
- **ENTÃO** a SPA exibe a página do evento com acesso ao identificador `42`

### Requirement: Rota inexistente na SPA
A SPA DEVE (MUST) exibir uma página "Página não encontrada", dentro do layout comum e com link para o catálogo, quando o caminho não corresponder a nenhuma rota.

#### Scenario: Caminho desconhecido
- **QUANDO** o usuário abre `/caminho-que-nao-existe`
- **ENTÃO** a SPA exibe "Página não encontrada" com o cabeçalho do layout comum
- **E** a página tem um link para `/`

### Requirement: Layout comum
A SPA DEVE (MUST) renderizar todas as páginas dentro de um layout comum com cabeçalho contendo o nome EventFlow e links de navegação para as rotas iniciais. A troca de página por esses links NÃO DEVE recarregar o documento.

#### Scenario: Layout presente em todas as páginas
- **QUANDO** o usuário abre qualquer rota da SPA
- **ENTÃO** o cabeçalho com o nome EventFlow e os links de navegação é exibido

#### Scenario: Navegação sem recarregar
- **QUANDO** o usuário clica no link "Meus ingressos" do cabeçalho estando no catálogo
- **ENTÃO** a SPA exibe a página "Meus ingressos" e o endereço muda para `/meus-ingressos`
- **E** o documento não é recarregado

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
