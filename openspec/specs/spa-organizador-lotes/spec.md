# spa-organizador-lotes Specification

## Purpose

Define a tela com que o Organizador cria, acompanha e remove os lotes de venda de um evento.

## Requirements

### Requirement: Página de lotes do evento
A SPA DEVE (MUST) ter a rota `/organizador/eventos/:eventoId/lotes`, alcançada por um link "Lotes de venda" na página do evento, que lista os lotes do evento (setor, nome, preço em reais, vendidos e disponíveis, período e situação) a partir de `GET /api/inventario/organizador/eventos/{id}/lotes`, com `Authorization: Bearer`. Sem sessão, DEVE (MUST) mostrar o convite para entrar, sem chamar a API. Sem lotes, DEVE (MUST) mostrar uma mensagem de lista vazia.

#### Scenario: Sem sessão
- **QUANDO** um visitante sem sessão abre a rota
- **ENTÃO** a SPA mostra o convite com "Entrar" e não chama a API

#### Scenario: Lotes listados
- **QUANDO** a API devolve um lote vigente e um futuro
- **ENTÃO** a página os mostra com a situação "Em venda" e "Aguardando"

#### Scenario: Sem lotes
- **QUANDO** a API devolve nenhum lote
- **ENTÃO** a página mostra a mensagem de lista vazia

### Requirement: Criar e remover lote
A página DEVE (MUST) oferecer um formulário (setor escolhido entre os do mapa, nome, preço, quantidade, início e fim) que cria o lote com `POST` e atualiza a lista, mostrando os erros da API (`400` com problemas, `409` com `CAPACIDADE_EXCEDIDA` como "A soma dos lotes passa a capacidade do setor." e `PERIODO_SOBREPOSTO` como "O período se sobrepõe a outro lote do setor."), e um botão "Remover" por lote, com confirmação, que chama `DELETE`; `LOTE_COM_VENDAS` DEVE (MUST) aparecer como "O lote já tem reservas ou vendas e não pode ser alterado.".

#### Scenario: Lote criado
- **QUANDO** o Organizador preenche o formulário e confirma
- **ENTÃO** a SPA envia `POST` com as datas em ISO e o preço como número e mostra o lote na lista

#### Scenario: Capacidade excedida
- **QUANDO** a API responde `409` com `CAPACIDADE_EXCEDIDA`
- **ENTÃO** a página mostra "A soma dos lotes passa a capacidade do setor." e mantém o formulário preenchido

#### Scenario: Remoção confirmada
- **QUANDO** o Organizador confirma a remoção de um lote
- **ENTÃO** a SPA chama `DELETE` e o lote sai da lista

#### Scenario: Remoção não confirmada
- **QUANDO** o Organizador não confirma
- **ENTÃO** nenhuma chamada é feita
