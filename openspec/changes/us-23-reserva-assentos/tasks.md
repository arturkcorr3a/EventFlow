# Tasks

Os grupos correspondem aos itens do checklist `Tasks` do cartão no Trello (US-23.1 a US-23.6), indicados entre parênteses. As decisões citadas (D1 a D8) estão em `design.md`.

## 1. Estratégia de bloqueio (US-23.1)

- [ ] 1.1 Registrar no `design.md` a estratégia de bloqueio (D1, D2, D3) e a alternativa do lock no Redis, a decidir pelo teste de carga (US-49)

## 2. Esquema e ajustes no E3

- [ ] 2.1 Criar a migração `V6__reserva.sql` (reserva e reserva_item) conforme o modelo de dados §5, sobre as tabelas das US-18 a US-20. Verificar com `BaseServiceIT` (histórico com as versões 1 a 6)
- [ ] 2.2 `ClockConfig` com `@ConditionalOnMissingBean` e `SecurityConfig` pública (D7)

## 3. Alocação tudo ou nada (US-23.2, US-23.3 e US-23.4)

- [ ] 3.1 Domínio: `SolicitacaoReserva`, `AlocacaoLotes` (sobre o `LoteVigente` da US-20), `Reserva`, `ReservaItem`, `Assento`, `Setor` e `EstadoReserva`, com testes unitários (virada de lote, prazo de 10 minutos, validação do pedido). Verificar com `./mvnw test` e cobertura do `domain` ≥ 70%
- [ ] 3.2 Aplicação: `ReservaService.reserve` e `find`, com o `EventoRepository` da US-18, o `CatalogoInvalidador` da US-21 e as portas `AssentoRepository`, `EstoqueLoteRepository` e `ReservaRepository`, travando assentos e lotes na ordem de D2. Teste unitário com Mockito
- [ ] 3.3 Persistência: adaptadores JDBC com `FOR UPDATE SKIP LOCKED` nos assentos e `FOR UPDATE` nos lotes, em ordem de `id`, escrita condicional dos assentos e decremento condicional dos lotes
- [ ] 3.4 API: `ReservaController` (`POST` e `GET`) com o contrato de D5, mapeamentos no `ApiExceptionHandler` e teste `@WebMvcTest`

## 4. Evento pela outbox (US-23.5)

- [ ] 4.1 `ReservaEventPayload` e `reservation.created` gravado com `OutboxRepository.registrar` na transação da reserva (D6)
- [ ] 4.2 `RESERVA` → `inventario.reservas` no mapa de tópicos do `KafkaPublicadorMensagens`, com teste unitário

## 5. Testes de integração (US-23.6)

- [ ] 5.1 `IntegrationTestSupport` com PostgreSQL, Kafka e JWKS em Testcontainers, tokens assinados e `MutableClock`
- [ ] 5.2 `ReservaIT` com os cenários de `reserva-assentos`
- [ ] 5.3 `ReservaConcurrencyIT`: 500 requisições simultâneas no mesmo assento e 50 na pista com 5 lugares
- [ ] 5.4 `ReservaEventosIT` com os cenários de "Evento de reserva criada" e "Mensagem de reserva publicada"

## 6. Documentação e verificação

- [ ] 6.1 Atualizar `services/inventario/README.md` (rotas, como testar), `docs/modelo-dados-conceitual.md` §13 e `docs/estrutura-mensageria-kafka.md` §9
- [ ] 6.2 Rodar `./mvnw -B spotless:check checkstyle:check verify` no Inventário, com todos os testes passando
