# spa-organizador-mapa Specification

## Purpose

Define a tela com que o Organizador monta o mapa de assentos de um evento, por grade ou importando JSON.

## Requirements

### Requirement: Página do mapa do evento
A SPA DEVE (MUST) ter a rota `/organizador/eventos/:eventoId/mapa`, alcançada por um link "Mapa de assentos" na página do evento, que carrega o mapa atual, deixa editar os setores e grava com `PUT /api/inventario/organizador/eventos/{id}/mapa` com `Authorization: Bearer`. Sem sessão, DEVE (MUST) mostrar o convite para entrar, sem chamar a API.

#### Scenario: Sem sessão
- **QUANDO** um visitante sem sessão abre a rota do mapa
- **ENTÃO** a SPA mostra o convite com "Entrar" e não chama a API

#### Scenario: Mapa carregado
- **QUANDO** a API devolve um setor `PISTA` e um `NUMERADO`
- **ENTÃO** a página lista os dois setores com tipo e capacidade

### Requirement: Edição de setores
A página DEVE (MUST) permitir adicionar e remover setores, escolhendo `PISTA` (capacidade) ou `NUMERADO` por grade (filas e assentos por fila), e DEVE (MUST) mostrar o total de assentos calculado antes de salvar. Erros `400` DEVEM (MUST) aparecer em lista, e `409` com `ASSENTO_EM_USO` DEVE (MUST) mostrar "Há assentos reservados ou vendidos que não podem ser removidos.", sem perder o que foi editado.

#### Scenario: Adicionar setor numerado por grade
- **QUANDO** o Organizador adiciona um setor numerado com 5 filas de 10 assentos
- **ENTÃO** a página mostra a capacidade 50 e, ao salvar, envia o setor com `grade` de 5 por 10

#### Scenario: Assento em uso
- **QUANDO** a API responde `409` com `ASSENTO_EM_USO`
- **ENTÃO** a página mostra a mensagem e mantém os setores editados

### Requirement: Importação de JSON
A página DEVE (MUST) aceitar um JSON colado no mesmo formato do corpo da API e preencher o editor com ele, recusando JSON malformado com a mensagem "O JSON informado não é válido." sem alterar o editor.

#### Scenario: JSON válido
- **QUANDO** o Organizador cola um JSON com dois setores e confirma a importação
- **ENTÃO** o editor passa a mostrar os dois setores

#### Scenario: JSON malformado
- **QUANDO** o texto colado não é JSON
- **ENTÃO** a página mostra "O JSON informado não é válido." e o editor não muda
