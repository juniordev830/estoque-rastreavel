# Roteiro de manutenção — Estoque Rastreável

## O que o código faz

Biblioteca Java 17 de entradas/saídas de estoque em memória, com catálogo, histórico de movimentações, reservas, lotes e relatórios. A persistência Oracle é opcional e guarda apenas snapshots de posições enviados explicitamente pelo chamador.

## Arquivos de referência

- `EstoqueService.java` e `Movimentacao.java`: serviço original e histórico.
- `CatalogoProdutos.java`: catálogo normalizado, fornecedores, vínculos e auditoria.
- `EstoqueLocalizado.java`, `LotesValidade.java`, `RelatoriosEstoque.java`: operações por depósito, FEFO e relatórios.
- `SnapshotPosicaoOracle.java`: adaptador JDBC e suas restrições em schema descartável.

## Executar verificações

```bash
mvn -B test
mvn -B package
java --class-path target/classes examples/PrimeiroEstoque.java
```

O exemplo deve mostrar 10 unidades no depósito e 3 na loja após o
atendimento de uma reserva de 2 unidades. O teste Oracle separado
(`bash scripts/testar-oracle.sh`) requer Docker, Maven, Java 17 e OpenSSL;
ele não é executado pelos testes unitários nem deve acessar banco real.

Use ambiente local e dados fictícios. O CI complementa, mas não substitui a inspeção do comportamento e das entradas de fronteira.

## Testes que não podem regredir

Testar saída acima do saldo, entrada com overflow, nome de produto em branco, snapshots imutáveis e saldo depois de erro.
Em `CatalogoProdutosTest`, um relógio que falha de forma determinística
deve preservar produtos, fornecedores, vínculos e auditoria. O evento de
criação do produto deve usar exatamente o instante de criação e apenas
uma leitura do relógio. Para rastrear reservas, crie duas com mesma
quantidade, referência e instante: cancelar IDs diferentes deve produzir
históricos diferentes. Confira a criação e o encerramento por ID, sem
alteração da ordem, da posição ou do cabeçalho do CSV legado. O CSV
rastreável é apenas exportação, não restauração automática. Em
`LotesValidadeTest`, receba um lote, recue o relógio UTC por um nanossegundo
antes do recebimento e confira que os alertas não o incluem. Na retomada
do instante de recebimento, ele aparece no alerta; após a virada do dia
aparece na lista de vencidos. Saldo e histórico não devem ser alterados.

No resumo por SKU, teste produto inativo, produto sem saldo, reservas em locais distintos,
transferências concorrentes e soma superior a Integer.MAX_VALUE. A consulta
não inclui nomes, custos, locais e referências, conserva a unidade de medida
e retorna uma lista imutável.

No CSV de contagem de eventos, confira os oito tipos em ordem fixa, inclusive
os tipos sem registros. Uma transferência gera duas linhas de eventos no
histórico detalhado e duas contagens de tipos distintos. O CSV agregado não
revela SKUs, locais, referências, IDs, instantes ou quantidades; um intervalo
invertido ou um limite ausente deve ser recusado sem alterar o estoque.

## Próxima melhoria útil

Se o escopo for ampliado, avaliar persistência transacional de catálogo, saldos, reservas e lotes. Não tratar o serviço em memória ou o snapshot opcional como estoque multiusuário persistente.

### Antes de abrir PR

- [ ] Teste ou exemplo reproduzível para a alteração.
- [ ] README atualizado se o comando ou escopo mudou.
- [ ] Dados privados e segredos fora do controle de versão.
- [ ] Revisão em branch, sem merge automático.

Valide nomes e referências fictícias contendo controles C0/C1, DEL, separadores Unicode e substitutos UTF-16 isolados: devem falhar antes de qualquer alteração no catálogo, no saldo ou na trilha. Acentos, emojis válidos e espaços comuns nas bordas preservam o comportamento documentado.

- Conferir a proteção de células CSV em posições, reposição e histórico com espaços Unicode, marcas de formato e sinais de largura cheia antes de valores semelhantes a fórmulas. A proteção é apenas da saída; nome, referência e histórico originais devem permanecer intactos.

- Na consulta de produtos, filtros de termo e categoria com controles antes/depois do texto, separadores de linha/parágrafo, controles bidirecionais ou substitutos UTF-16 sem par são recusados, sem ampliar a listagem. Verificar compatibilidade de filtros nulos/vazios/espaços comuns, consulta parcial e Unicode válido e conferir auditoria inalterada. O consumidor extraído repete a recusa de filtro com NUL.

## Resumo por unidade de medida

Os testes de `RelatoriosEstoqueTest` verificam separação entre unidades, saldo zero, produtos inativos, valores acima de `Integer.MAX_VALUE`, imutabilidade e ausência de gravação. O teste de pacote também executa a exportação agregada a partir da biblioteca extraída.
