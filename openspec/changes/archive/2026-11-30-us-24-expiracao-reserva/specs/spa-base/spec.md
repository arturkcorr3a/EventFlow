# Spec Delta

## MODIFIED Requirements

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

## ADDED Requirements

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
