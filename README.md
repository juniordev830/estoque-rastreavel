# Estoque Rastreável

**Navegação** · [Funcionalidades](#funcionalidades) · [Requisitos e execução](#requisitos-e-execução) · [Exemplo de uso](#exemplo-de-uso) · [Código e estudo](docs/ENGENHARIA_REVERSA.md)

Biblioteca de domínio em **Java 17** para controlar entradas, saídas, produtos, fornecedores, depósitos, reservas, inventário, lotes com validade e relatórios.

O serviço original `EstoqueService` e seu modelo `Movimentacao` foram preservados. As novas funcionalidades são módulos adicionais, sem dependências de runtime além do JDK.

## Funcionalidades

| Módulo | Recursos |
| --- | --- |
| `EstoqueService` | Entradas e saídas básicas, saldo não negativo, histórico e proteção contra overflow |
| `CatalogoProdutos` | SKU normalizado, nome, categoria, unidade, mínimo/máximo, custo, ativação, fornecedores e auditoria |
| `EstoqueLocalizado` | Depósitos, entradas, retiradas, transferências atômicas, reservas, atendimento, cancelamento, contagem física e histórico |
| `LotesValidade` | Recebimento de lotes, validade, consumo FEFO (primeiro a vencer, primeiro a sair), alertas e rastreabilidade |
| `RelatoriosEstoque` | Valor estimado, estoque disponível, posições críticas, sugestões de reposição, CSV seguro e Markdown |

Para auditar um período sem percorrer todo o relatório no cliente, use
`estoque.historicoNoPeriodo(sku, local, inicio, fim)`. Os limites são
`Instant` inclusivos; use `null` para não filtrar por SKU ou local.
Os eventos são retornados em ordem de registro, sem alterar o estoque.
Use `relatorios.exportarEventosCsv(sku, local, inicio, fim)` para exportar
o mesmo recorte, com o mesmo cabeçalho do CSV completo. Se não houver eventos
no período, a saída contém somente o cabeçalho.

## Requisitos e execução

JDK 17 e Maven. Execute na raiz:

```bash
mvn -B test
```

O CI executa os testes em cada push e pull request. A suíte utiliza JUnit 5, `Clock` fixo para datas determinísticas e verifica fluxos normais, falhas, atomicidade, histórico, segurança de CSV e casos de borda.

## Exemplo de uso

```java
import br.junior.estoque.*;
import java.math.BigDecimal;

var catalogo = new CatalogoProdutos();
catalogo.cadastrarProduto("MOUSE-01", "Mouse USB", "Periféricos",
        CatalogoProdutos.Unidade.UNIDADE, 5, 20, new BigDecimal("35.90"));

var estoque = new EstoqueLocalizado(catalogo);
estoque.cadastrarLocal("DEP", "Depósito principal");
estoque.cadastrarLocal("LOJA", "Ponto de venda");
estoque.receber("MOUSE-01", "DEP", 15, "NF-100");
estoque.transferir("MOUSE-01", "DEP", "LOJA", 5, "TR-10");

var reserva = estoque.reservar("MOUSE-01", "LOJA", 2, "PED-001");
estoque.atenderReserva(reserva.id());

var relatorios = new RelatoriosEstoque(catalogo, estoque);
System.out.println(relatorios.resumo());
System.out.println(relatorios.exportarPosicoesCsv());
```

Para preparar a lista de compras em uma planilha, use
`relatorios.exportarReposicaoCsv()`. O CSV inclui somente as sugestões
de reposição dos produtos ativos: o disponível desconta reservas, e o
custo estimado multiplica a quantidade sugerida pelo custo cadastrado.
A exportação não altera o estoque e retorna só o cabeçalho quando não há sugestões.

## Regras e segurança

- Quantidades devem ser positivas; saldos não podem ficar negativos.
- Reservas diminuem o **disponível**, mas não o físico até o atendimento.
- Transferências verificam origem e destino antes de alterar ambos.
- No estoque por depósito, os dois registros de uma transferência compartilham
  o mesmo instante. A criação, o cancelamento e o atendimento de uma reserva
  também usam o mesmo instante em seu evento de histórico correspondente.
  Se o relógio falhar, a operação não altera saldos, reservas nem o histórico.
  Atendimento e cancelamento também são recusados se o relógio indicar um
  instante anterior à criação da reserva; a reserva permanece ativa.
- Ajustes de inventário não podem reduzir o saldo abaixo das reservas ativas.
- Entradas em produtos e depósitos inativos são bloqueadas.
- O consumo de lotes usa validade crescente e rejeita retirada acima do saldo válido.
  No recebimento, a data usada para validar o vencimento e o horário gravado
  vêm do mesmo instante UTC. A validade e o histórico também usam um único
  instante UTC para todos os lotes de uma retirada. Se o relógio recuar,
  prévia e retirada não usam lotes cujo recebimento esteja depois desse
  instante. Se não houver outros lotes válidos suficientes, não há baixa
  parcial nem registro de saída.
  A consulta `disponivel(sku, data)` usa o saldo atual dos lotes recebidos
  até essa data UTC e válidos nela; não reconstrói o saldo histórico.
  Use `planejarConsumo(sku, quantidade)` para conferir quais lotes seriam
  separados, sem baixar saldo nem registrar saída. O plano não é uma reserva
  e pode mudar antes da retirada. Veja os [critérios da prévia FEFO](docs/specs/002-prever-separacao-fefo.md).
  Se o operador precisar confirmar a separação exibida, use
  `preverConsumo(sku, quantidade)` e passe o plano a
  `confirmarConsumo(plano, referencia)`. Uma separação diferente não baixa
  saldo. Cada plano só pode ser confirmado uma vez, na mesma instância
  que o emitiu; ele não reserva lotes nem é persistido. Veja os [critérios de confirmação](docs/specs/003-confirmar-plano-fefo.md).
- Exportações CSV colocam campos entre aspas, duplicam aspas internas e mitigam fórmulas.
- Eventos e snapshots retornados são imutáveis para os consumidores.
- Custos são decimais (`BigDecimal`), evitando arredondamento binário.

## Limitações importantes

**Os módulos `EstoqueLocalizado` e `LotesValidade` são independentes.** Para uma aplicação que use ambos, a sincronização transacional entre movimentos físicos e lotes deverá ser implementada em uma camada de aplicação; não presuma que o saldo de lotes se atualiza automaticamente quando um depósito recebe ou transfere itens.

Os dados permanecem **em memória** e desaparecem ao encerrar o processo. Não há banco de dados, API HTTP, autenticação, interface, multiempresa nem persistência. Os serviços sincronizam operações dentro de cada instância, mas não oferecem transações distribuídas entre módulos. O valor de estoque é uma estimativa baseada no custo cadastrado, não uma avaliação contábil completa.

## Snapshot opcional em Oracle

`SnapshotPosicaoOracle` guarda, por UUID, uma cópia de uma posição de
estoque com SKU, depósito, quantidades e instante UTC com precisão de
microssegundos. Não substitui o estoque em memória e não grava
automaticamente. Para um teste completo em uma instância Oracle Free
descartável, use Java 17, Maven, Docker, Bash e OpenSSL:

```sh
bash scripts/testar-oracle.sh
```

Para experimentar o adaptador em um **schema de estudo separado**, aplique
`src/main/resources/oracle/snapshot-posicao.sql` uma vez e forneça uma
conexão Oracle JDBC ao adaptador. O chamador controla a transação:

```java
var repo = new SnapshotPosicaoOracle();
var id = java.util.UUID.randomUUID();
repo.registrar(conexao, new SnapshotPosicaoOracle.Captura(
        id, java.time.Instant.now(), estoque.consultar("MOUSE-01", "DEP")));
var captura = repo.consultar(conexao, id);
```

O teste confirma leitura em outra conexão, rollback, ausência de
sobrescrita e restrições do Oracle. O perfil de integração adiciona o
driver apenas para testes; o build padrão não depende de Oracle.
O banco da CI é descartável, sem dados reais ou implantação externa.
Veja a [especificação](docs/specs/001-snapshot-oracle.md).

## Organização

- `src/main/java/br/junior/estoque/EstoqueService.java` — domínio original.
- `src/main/java/br/junior/estoque/Movimentacao.java` — registro original.
- `src/main/java/br/junior/estoque/CatalogoProdutos.java` — produtos, fornecedores e auditoria.
- `src/main/java/br/junior/estoque/EstoqueLocalizado.java` — depósitos, reservas e inventário.
- `src/main/java/br/junior/estoque/LotesValidade.java` — lotes e validade.
- `src/main/java/br/junior/estoque/RelatoriosEstoque.java` — indicadores e exportações.
- `src/test/java/br/junior/estoque/` — testes JUnit.

Os exemplos usam dados fictícios. Não versionar credenciais ou dados pessoais. Licença ainda não definida.

## Documentação para manutenção

O [guia de validação](docs/GUIA_DE_VALIDACAO.md) contém testes de regressão, pontos críticos e critérios para revisar a próxima alteração.

## Código e roteiro de estudo

Qual invariante deve ligar saldo físico, quantidade reservada e estoque disponível? O [guia de engenharia reversa](docs/ENGENHARIA_REVERSA.md) reúne o mapa dos módulos e uma pergunta técnica baseada no projeto.

Mantido por [João Junior](https://github.com/juniordev830).
