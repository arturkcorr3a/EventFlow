# Design

## Context

Motivação e escopo em `proposal.md`; requisitos no delta de `specs/reserva-assentos` e de `specs/spa-base`.

Estado que a US-23 deixou e que esta mudança usa:

- `reserva` com `estado`, `expira_em` e `encerrada_em`; `reserva_item` com `lote_id` e `assento_id`.
- A ordem fixa dos locks (design D2 da US-23): assentos por `id`, depois lotes por `id`.
- A outbox e o relay da US-18, que desde a US-23 publicam os eventos do agregado `RESERVA` em `inventario.reservas`, e o `ReservaEventPayload`, que monta a mensagem.
- O `MutableClock` do `IntegrationTestSupport`, registrado como o `Clock` do serviço.

## Goals / Non-Goals

**Goals:**

- Expirar toda reserva `ATIVA` vencida em até um intervalo do worker (1 s) depois do prazo, numa transação que devolve os lugares e grava o evento.
- Sobreviver a reinício: nada do prazo fica em memória.
- Deixar a devolução pronta para a US-25 (cancelamento).

**Non-Goals:**

- Consumir `order.paid` (US-32). Aqui só a regra de domínio que recusa confirmar uma reserva encerrada ou vencida.
- Compensar o pagamento aprovado depois da expiração (risco 1 do modelo de dados §12, US-32).

## Decisions

### D1. Varredura no PostgreSQL com `SKIP LOCKED`

O cartão oferece duas opções: varredura de reservas vencidas com `SKIP LOCKED`, ou eventos de chave expirada do Redis com varredura de segurança. A mudança usa só a varredura:

```sql
SELECT id FROM reserva
WHERE estado = 'ATIVA' AND expira_em <= :agora
ORDER BY expira_em
LIMIT :limite
FOR UPDATE SKIP LOCKED
```

O prazo já está no banco (modelo de dados §5, "expiração estrita, mesmo com reinício"), então o reinício não perde nada: a primeira varredura depois da subida pega o que venceu no intervalo. `SKIP LOCKED` deixa várias instâncias do serviço varrerem em paralelo sem expirar a mesma reserva duas vezes. Os eventos de chave expirada do Redis são entregues no máximo uma vez e só enquanto há um assinante conectado, então exigiriam a mesma varredura como garantia, e o Inventário ainda não usa Redis (design D1 da US-23).

Um índice parcial `reserva (expira_em) WHERE estado = 'ATIVA'` (migração `V7`) mantém a varredura barata quando a tabela cresce.

O intervalo do worker é `RESERVA_EXPIRATION_INTERVAL` (padrão `1s`). Com ele, a reserva expira entre 10 min e 10 min + 1 s depois da criação. "Exatamente 10 minutos" é garantido pelo lado de quem lê: a partir de `expira_em` a reserva já não pode ser confirmada (D3), mesmo que o worker ainda não a tenha encerrado.

### D2. Devolução atômica reaproveitável (`LiberacaoReserva`)

Componente da camada `application`, chamado dentro da transação de quem o usa:

1. A reserva já está travada pela varredura (US-24) ou por `SELECT … FOR UPDATE` (US-25).
2. `AssentoRepository.lockAssentos` trava os assentos dos itens, em ordem de `id`; `changeAssentos(RESERVADO → LIVRE)` é condicional e confere a contagem.
3. `EstoqueLoteRepository.lockBySetores` trava os lotes, em ordem de `id`; `giveBack(lote, n)` devolve os lugares de cada lote, contando os itens.
4. `ReservaRepository.close(id, ATIVA → estado final, encerrada_em)` é condicional ao estado `ATIVA`.
5. `OutboxRepository.registrar` (da US-18) grava o evento com o `payload` da reserva encerrada, montado pelo `ReservaEventPayload` da US-23.
6. `CatalogoInvalidador.invalidar()` (US-21) avisa o catálogo de que a disponibilidade mudou; tem efeito depois do commit. Como a regra `LoteVigente` da US-20 é calculada a cada leitura, um lote que volta a ter lugares volta a valer sozinho.

A ordem dos locks é sempre reserva, assentos e lotes. A reserva da US-23 não trava `reserva` (só insere), então nenhuma combinação de reserva, expiração e cancelamento trava as mesmas linhas em ordem inversa.

### D3. Estados finais no domínio

`Reserva.expire(agora)` exige `ATIVA` e `agora >= expiraEm`, e devolve a reserva `EXPIRADA` com `encerradaEm = agora`. `Reserva.confirm(agora)` exige `ATIVA` e `agora < expiraEm`; caso contrário lança `ReservaEncerradaException`. Isso fixa o critério 3 no domínio: o consumidor de `order.paid` da US-32 chama `confirm` e recebe a recusa, e `EXPIRADA` nunca volta a `ATIVA`, porque nenhuma transição sai de um estado final.

### D4. Uma transação por lote de reservas

`ExpiracaoReservaService.expireDue()` expira até 50 reservas numa transação e devolve quantas expirou; o worker repete enquanto houver vencidas. Cada reserva continua tudo ou nada, porque uma falha desfaz o lote inteiro, que é retomado no ciclo seguinte.

### D5. Contagem regressiva na SPA

Página `/reservas/:reservaId` (rota nova em `spa-base`), que carrega `GET /api/inventario/reservas/{id}` com o access token e mostra os lugares, o valor total e o tempo restante em `mm:ss`, recalculado a cada segundo a partir de `expiraEm` (e não de um contador local, que atrasaria com a aba em segundo plano). Ao chegar a zero, ou se a reserva já vier `EXPIRADA`, mostra "Reserva expirada. Os lugares voltaram à venda." A página fica sem link no menu: o fluxo que leva a ela (mapa de assentos, US-22, e checkout, E5) ainda não existe.

### D6. Estratégia de testes por cenário

| Cenários | Teste |
|---|---|
| Transições `expire` e `confirm` | `ReservaTest` (unitário) |
| Orquestração da devolução e da varredura | `ExpiracaoReservaServiceTest` (Mockito) |
| Reserva vencida expira, assentos e lotes devolvidos, evento na outbox e no Kafka; reserva no prazo não expira | `ExpiracaoReservaIT`, com o `MutableClock` avançando 9 min 59 s e depois 1 s |
| Reinício durante o prazo | `ExpiracaoReservaIT`: o serviço cria a reserva num banco próprio, é encerrado, o relógio avança e uma nova instância a expira |
| Contagem regressiva | `ReservaPage.test.tsx` com relógio falso do Vitest |

## Risks / Trade-offs

- **Avanço do relógio compartilhado nos testes:** o `MutableClock` é o mesmo para todas as classes de IT, então avançá-lo expira reservas de testes anteriores. Os testes da US-23 conferem o estado logo depois de criar, e os lotes ficam à venda por 30 dias, então o avanço não os afeta.
- **Latência de até 1 s:** aceitável, e a regra de confirmação (D3) não depende dela.
