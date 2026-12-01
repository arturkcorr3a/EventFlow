# spa-catalogo Specification

## Purpose

Define as telas públicas do catálogo de eventos e da página do evento.

## Requirements

### Requirement: Catálogo de eventos
A rota `/` da SPA DEVE (MUST) mostrar o catálogo, sem exigir sessão, com um campo de busca por nome, filtros de cidade, categoria e período (de e até) e a lista de eventos publicados (nome, data e hora, local e cidade, imagem quando houver) com link para `/eventos/:eventoId`, paginada. As chamadas DEVEM (MUST) ir para `GET /api/inventario/catalogo/eventos` com os filtros preenchidos. Sem resultados, DEVE (MUST) mostrar "Nenhum evento encontrado.", e em falha, "Não foi possível carregar o catálogo.".

#### Scenario: Lista inicial
- **QUANDO** o visitante abre `/` e a API devolve dois eventos
- **ENTÃO** a página mostra os dois com link para a página de cada um e não envia `Authorization`

#### Scenario: Busca e filtros
- **QUANDO** o visitante digita "rock", escolhe a cidade e aplica
- **ENTÃO** a SPA chama a API com `q=rock` e `cidade=` e mostra o resultado

#### Scenario: Sem resultados
- **QUANDO** a API devolve nenhum evento
- **ENTÃO** a página mostra "Nenhum evento encontrado."

#### Scenario: Paginação
- **QUANDO** há mais de uma página
- **ENTÃO** a página oferece "Anterior" e "Próxima" e pede a página correspondente

### Requirement: Página do evento
A rota `/eventos/:eventoId` DEVE (MUST) mostrar o evento (nome, descrição, data e hora, local, cidade, imagem) e, por setor, o nome, o lote vigente com preço em reais, a quantidade disponível e a situação ("Disponível" ou "Esgotado"/"Indisponível"), a partir de `GET /api/inventario/catalogo/eventos/{id}`, sem exigir sessão. Evento inexistente (`404`) DEVE (MUST) mostrar "Evento não encontrado.".

#### Scenario: Setores com preço
- **QUANDO** a API devolve um setor com lote vigente de 50,00 e 80 ingressos
- **ENTÃO** a página mostra o setor, "R$ 50,00", "80" disponíveis e "Disponível"

#### Scenario: Setor sem lote em venda
- **QUANDO** `loteVigente` é nulo
- **ENTÃO** a página mostra o setor como "Indisponível", sem preço

#### Scenario: Evento não encontrado
- **QUANDO** a API responde `404`
- **ENTÃO** a página mostra "Evento não encontrado."
