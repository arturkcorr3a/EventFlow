# Spec Delta

## ADDED Requirements

### Requirement: Dados de teste
O repositório DEVE (MUST) oferecer um script que popula o ambiente de pé só pelas APIs públicas (Admin API do Keycloak, IAM e Inventário pelo API Gateway), sem escrever nos bancos. O script DEVE criar usuários de todos os papéis da plataforma com uma senha conhecida e eventos publicados com imagem, mapa e lotes vigentes. Ele DEVE poder rodar de novo sem duplicar dados.

#### Scenario: Ambiente populado depois da subida
- **QUANDO** o desenvolvedor executa `scripts/seed.sh` com o ambiente de pé e o realm sem usuários
- **ENTÃO** o script termina com sucesso
- **E** existem usuários com os papéis `ADMIN`, `OPERADOR`, `ORGANIZADOR` e `CLIENTE`, que entram com a senha impressa pelo script
- **E** existe um credenciamento de organizador `PENDENTE` para o Admin aprovar
- **E** o catálogo público lista eventos publicados com setores e lote vigente

#### Scenario: Seed executado de novo
- **QUANDO** `scripts/seed.sh` é executado uma segunda vez
- **ENTÃO** o script termina com sucesso
- **E** nenhum usuário, credenciamento ou evento é duplicado

#### Scenario: Ambiente fora do ar
- **QUANDO** o script é executado sem o ambiente de pé
- **ENTÃO** ele termina com código diferente de zero e diz qual endereço não respondeu

### Requirement: Compra de teste
O repositório DEVE (MUST) oferecer um script que faz uma compra pelos mesmos caminhos que a SPA vai usar: reserva de lugares de pista no Inventário, pedido com `Idempotency-Key` e pagamento no Checkout com um cartão de teste do simulador. O script DEVE esperar o resultado do webhook e imprimir os identificadores criados, e DEVE poder parar depois da reserva ou do pedido.

#### Scenario: Compra aprovada
- **QUANDO** `scripts/compra-teste.sh` é executado depois do seed, sem opções
- **ENTÃO** o pedido termina `PAGO`
- **E** a reserva no Inventário termina `CONFIRMADA`

#### Scenario: Parar na reserva
- **QUANDO** o script é executado com `--ate reserva`
- **ENTÃO** ele cria só a reserva `ATIVA` e imprime o endereço dela na SPA

### Requirement: Dados de teste verificados no CI
O smoke test do CI DEVE (MUST) executar o seed duas vezes e uma compra de teste completa, depois da verificação do ambiente, para que uma mudança de contrato que quebre os scripts reprove o PR.

#### Scenario: Contrato alterado sem atualizar o seed
- **QUANDO** um PR muda uma rota ou um corpo usado pelos scripts sem atualizá-los
- **ENTÃO** o estágio de smoke test falha
