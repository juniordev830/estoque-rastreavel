# Prever a separação por validade

A equipe pode conferir quais lotes separar antes de efetivar a retirada.

## Critérios de aceitação

- `planejarConsumo(sku, quantidade)` retorna número do lote, validade e
  quantidade a separar, na ordem do consumo atual: primeiro pela validade
  e depois pelo número do lote.
- O plano usa a data UTC do módulo e ignora lotes vencidos, zerados e de
  outros produtos. Falta de saldo rejeita o plano inteiro.
- O resultado é um snapshot imutável e não mexe em saldo nem histórico.
  Não é uma reserva: se o estoque ou a data mudar, a separação pode mudar.
- `consumir` recalcula pelo mesmo caminho e preserva o contrato existente,
  inclusive o saldo agregado que ultrapassa o limite de `int`.
