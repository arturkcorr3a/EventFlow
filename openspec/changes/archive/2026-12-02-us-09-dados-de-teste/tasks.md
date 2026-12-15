# Tasks

## 1. Scripts

- [x] 1.1 `scripts/seed/lib.sh` com as funções comuns: `request` (para no status inesperado), `api` (API Gateway com token), `user_token` (password grant do `eventflow-iam`), `env_value` (lê o `.env` sem carregá-lo) e `wait_for_environment`
- [x] 1.2 `scripts/seed.sh`: usuários no Keycloak (cria ou redefine a senha), `ADMIN` pela Admin API, perfis no IAM, `OPERADOR` pelo IAM, credenciamento aprovado e pendente; eventos de `scripts/seed/eventos.json` com imagem, mapa, lotes e publicação, pulando os que já existem
- [x] 1.3 `scripts/seed/eventos.json` com seis eventos em datas relativas e as capas `scripts/seed/*.jpg`
- [x] 1.4 `scripts/compra-teste.sh`: reserva de pista, pedido com `Idempotency-Key`, pagamento, espera do webhook e da confirmação da reserva; opções `--ate`, `--evento`, `--setor`, `--quantidade`, `--cartao` e `--cliente`

## 2. CI e documentação

- [x] 2.1 Smoke test do `ci.yml`: seed duas vezes e uma compra completa depois do `check-environment.sh`; scripts novos no filtro `environment`
- [x] 2.2 Seção "Dados de teste" no README da raiz, com usuários, eventos e exemplos do `compra-teste.sh`
- [x] 2.3 `openspec validate us-09-dados-de-teste --strict`; `bash -n` nos scripts; CI verde (`ci-ok`) com o smoke test rodando os scripts contra o ambiente do Compose
