# Checkout

Pedidos, checkout e transações. Mantém a máquina de estados do pedido (Criado, Reservado, Aguardando, Pago, Expirado), exige `Idempotency-Key` nas requisições de compra, integra o simulador de gateway de pagamento e publica os eventos de pagamento no Kafka pelo padrão Transactional Outbox.
