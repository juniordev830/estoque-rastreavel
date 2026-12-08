# Confirmar uma prévia FEFO

- `preverConsumo(sku, quantidade)` devolve um plano imutável com o SKU normalizado, a quantidade e os lotes ordenados, sem reservar.
- `confirmarConsumo(plano, referencia)` recalcula a separação no dia UTC da confirmação dentro do mesmo bloqueio usado pelo consumo. Só registra se números dos lotes, validades, ordem e quantidades ainda coincidirem.
- Se a separação mudou ou o saldo válido não basta, não altera saldos nem acrescenta histórico. A aplicação pode pedir nova prévia; alterações sem efeito na separação não invalidam o plano.
- As APIs anteriores, o armazenamento e a persistência Oracle não mudam. Uma confirmação bem-sucedida invalida aquele objeto de plano, mesmo que ainda exista saldo. Só a instância que emitiu o plano pode confirmá-lo. Falha não consome o plano. Nada é registrado fora da memória: não é reserva nem idempotência persistente.
