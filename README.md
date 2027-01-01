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
| `RelatoriosEstoque` | Valor estimado, estoque disponível, resumo por SKU, contagem de eventos, posições críticas, sugestões de reposição, CSV seguro e Markdown |

Para auditar um período sem percorrer todo o relatório no cliente, use
`estoque.historicoNoPeriodo(sku, local, inicio, fim)`. Os limites são
`Instant` inclusivos; use `null` para não filtrar por SKU ou local.
Os eventos são retornados em ordem de registro, sem alterar o estoque.
Use `relatorios.exportarEventosCsv(sku, local, inicio, fim)` para exportar
o mesmo recorte, com o mesmo cabeçalho do CSV completo. Se não houver eventos
no período, a saída contém somente o cabeçalho.

Para compartilhar apenas a atividade do período, use
`relatorios.exportarContagemEventosCsv(inicio, fim)`. O CSV possui somente
`tipo;eventos`, uma linha para cada tipo (inclusive zero) e limites de tempo
inclusivos. Não contém SKUs, locais, referências, IDs, datas, saldos ou custos;
conta registros, não unidades movimentadas. Uma transferência completa gera
um registro de origem e outro de destino. A contagem é uma leitura pontual
sem alteração do estoque; não substitui a trilha detalhada de auditoria.

### Situação histórica das reservas

Use `relatorios.resumoReservasEm(referencia)` ou
`relatorios.exportarResumoReservasCsv(referencia)` para contar os registros
de reserva ativos, atendidos e cancelados em um instante inclusivo. Reservas
criadas depois da referência são excluídas; as finalizadas depois ainda eram
ativas. O CSV tem apenas `estado;reservas`, inclusive estados com zero, sem
SKU, local, referências, quantidades ou identificadores. É uma leitura
imutável das reservas retidas em memória, não reconstrói o saldo histórico
nem prevê operações futuras. Contagens pequenas não garantem anonimato.

## Arquitetura e fluxo de dados

<!-- mapa-arquitetura: referencia-2026-12-17 -->
```mermaid
flowchart TD
    subgraph MAPA["Fluxo do projeto"]
        app(["Aplicação Java"])
        subgraph core["DOMÍNIO DO ESTOQUE"]
            legado("Histórico independente<br/>EstoqueService.java")
            estoque("Posições e reservas<br/>EstoqueLocalizado.java")
            lotes("Consumo por validade e alertas UTC<br/>LotesValidade.java")
            catalogo("Cadastro, filtros/texto validados e auditoria<br/>CatalogoProdutos.java")
        end
        subgraph output["RELATÓRIOS"]
            rel("Visão consistente, totais por SKU/unidade, reposição agregada, situação histórica de reservas e CSV/Markdown validados<br/>RelatoriosEstoque.java")
        end
        subgraph storage["PERSISTÊNCIA OPCIONAL"]
            snapshot("Captura de posições<br/>SnapshotPosicaoOracle.java")
            banco[("Oracle")]
        end
        subgraph distribuicao["DISTRIBUIÇÃO INTERNA"]
            fontes("Fontes e exemplos permitidos")
            pacote("ZIP reproduzível e publicação exclusiva<br/>scripts/package_candidate.py")
            fontes -->|"valida e coleta"| pacote
        end
        app -->|"registra movimentos"| legado
        app -->|"opera por local"| estoque
        app -->|"controla lotes"| lotes
        estoque -->|"consulta SKUs"| catalogo
        lotes -->|"consulta SKUs"| catalogo
        rel -->|"captura metadados do mesmo catálogo"| catalogo
        rel -->|"lê posições e eventos com ID de reserva"| estoque
        app -.->|"envia captura explícita"| snapshot
        snapshot -->|"grava via JDBC"| banco
    end
    classDef coreCard fill:#f0f4ff,stroke:#5975a2,color:#17243b
    classDef outputCard fill:#effbf4,stroke:#537b66,color:#17243b
    classDef storageCard fill:#fff6eb,stroke:#95664c,color:#17243b
    class legado,estoque,lotes,catalogo coreCard
    class rel outputCard
    class snapshot,banco storageCard
    class fontes,pacote outputCard
    style core fill:#dce7fa,stroke:#5975a2,color:#17243b,rx:12px,ry:12px
    style output fill:#dceee5,stroke:#537b66,color:#17243b,rx:12px,ry:12px
    style storage fill:#f5e6d9,stroke:#95664c,color:#17243b,rx:12px,ry:12px
    linkStyle default stroke:#806b99,stroke-width:1.3px
    style MAPA fill:#e4e8fb,stroke:#9b8cba,color:#232642,rx:14,ry:14
```

O [serviço original](src/main/java/br/junior/estoque/EstoqueService.java)
continua independente. O [estoque por local](src/main/java/br/junior/estoque/EstoqueLocalizado.java)
e o [controle de lotes](src/main/java/br/junior/estoque/LotesValidade.java)
usam o catálogo, mas mantêm estados próprios. Os
[relatórios](src/main/java/br/junior/estoque/RelatoriosEstoque.java)
consultam o mesmo catálogo associado ao estoque por local, preservando uma
visão coerente durante as operações concorrentes. O
[adaptador Oracle](src/main/java/br/junior/estoque/SnapshotPosicaoOracle.java)
grava só a captura que o chamador envia; não sincroniza as movimentações.

## Requisitos e execução

JDK 17 e Maven. Execute na raiz:

```bash
mvn -B test
```

O CI executa os testes unitários e a integração com Oracle descartável em cada push e pull request. A suíte utiliza JUnit 5, `Clock` fixo para datas determinísticas e verifica fluxos normais, falhas, atomicidade, histórico, segurança de CSV e casos de borda.

## Exemplo de uso

Na raiz de um clone, rode o [exemplo completo](examples/PrimeiroEstoque.java)
com os mesmos JDK 17 e Maven dos testes. Não é preciso instalar Oracle,
configurar credenciais ou criar arquivos de dados.

```bash
mvn -B compile
java --class-path target/classes examples/PrimeiroEstoque.java
```

O exemplo recebe 15 unidades no depósito, transfere 5 para a loja e atende
uma reserva de 2 unidades na loja. O CSV deve mostrar 10 no depósito e 3
na loja, ambas as posições com zero unidades reservadas:

```csv
sku;produto;local;fisico;reservado;disponivel;custo_unitario
"MOUSE-01";"Mouse USB";"DEP";10;0;10;35.90
"MOUSE-01";"Mouse USB";"LOJA";3;0;3;35.90
```

Para preparar a lista de compras em uma planilha, use
`relatorios.exportarReposicaoCsv()`. O CSV inclui somente as sugestões
de reposição dos produtos ativos: o disponível desconta reservas, e o
custo estimado multiplica a quantidade sugerida pelo custo cadastrado.
A exportação não altera o estoque e retorna só o cabeçalho quando não há sugestões.

Para compartilhar o planejamento de compras sem expor SKUs, nomes, locais,
custos ou referências, use `relatorios.reposicaoPorUnidade()` ou
`relatorios.exportarReposicaoPorUnidadeCsv()`. O resumo contém a unidade,
a contagem de produtos ativos abaixo do mínimo e a quantidade total sugerida
(em `long`), usando o disponível descontadas as reservas e o máximo de cada
produto. Não mistura medidas diferentes, omite unidades sem sugestões, não
realiza compras nem altera o estoque. Os totais podem revelar informações
em grupos pequenos; não constituem anonimização.

### Resumo de quantidades por produto

`relatorios.resumoPorProduto()` devolve uma lista imutável em ordem de SKU, com
unidade de medida, situação ativa/inativa, quantidades físicas, reservadas e
disponíveis (em `long`). Agrega todos os locais, incluindo produtos sem saldo
com quantidades zero. Ao contrário de um total geral, mantém unidades de
medida separadas por produto; não soma litros, caixas e peças como se fossem
equivalentes. Usa uma única leitura consistente do estoque e do catálogo,
não altera os dados e não inclui nomes, custos, locais ou referências.
O SKU ainda pode ser sensível; a saída não é anonimizada.

```java
for (var item : relatorios.resumoPorProduto()) {
    System.out.println(item.sku() + ": " + item.disponivel() + " " + item.unidade());
}
```

### Resumo agregado por unidade de medida

`relatorios.resumoPorUnidade()` e `relatorios.exportarResumoPorUnidadeCsv()`
agrupam apenas produtos com a mesma unidade (UNIDADE, CAIXA, QUILOGRAMA,
LITRO). Incluem produtos inativos e sem saldo, contam produtos e ativos
separadamente e apresentam quantidades físicas, reservadas e disponíveis.
A leitura é consistente e não altera o estoque. O CSV não contém SKU, nomes,
locais, custos ou referências; em grupos pequenos os totais ainda podem
permitir inferências. Não converte caixas, litros ou quilogramas entre si.
Sem produtos, o CSV contém apenas o cabeçalho.

## Regras e segurança

- Quantidades devem ser positivas; saldos não podem ficar negativos.
- Campos textuais do catálogo, locais e referências de operações são de uma linha:
  rejeitam controles C0/C1 (incluindo DEL), separadores Unicode de linha/parágrafo
  e pares UTF-16 incompletos antes de remover espaços das bordas. Também
  recusam controles explícitos de direção bidirecional (U+061C, U+200E/U+200F,
  U+202A–U+202E e U+2066–U+2069), que podem reorganizar visualmente células
  em relatórios. Acentos, letras RTL comuns e emojis com ZWJ são preservados; a recusa não grava saldo, histórico ou auditoria.
- A consulta `catalogo.listarProdutos(termo, categoria, ativo)` valida os caracteres
  dos filtros antes de remover espaços: controles, separadores de linha/parágrafo,
  controles bidirecionais e UTF-16 malformado falham, inclusive quando um controle
  sozinho seria reduzido a uma consulta geral. `null`, texto vazio e somente
  espaços comuns continuam sem filtro; buscas parciais e categorias sem distinguir
  maiúsculas/minúsculas mantêm a compatibilidade. A consulta não altera o catálogo
  e essa validação não constitui autorização de acesso.
- Os códigos de SKU, fornecedor, local e lote têm no máximo 50 unidades UTF-16,
  inclusive após a normalização em maiúsculas. Expansões Unicode que excedem
  esse limite são recusadas antes do cadastro, evitando códigos inacessíveis
  pela própria consulta; códigos válidos existentes mantêm a normalização.
- O catálogo prepara o evento de auditoria antes de modificar produtos,
  fornecedores ou vínculos. Se o relógio falhar, a alteração não é aplicada
  nem registrada; o cadastro do produto usa o mesmo instante de criação e de auditoria.
- Reservas diminuem o **disponível**, mas não o físico até o atendimento.
- Transferências verificam origem e destino antes de alterar ambos.
- No estoque por depósito, os dois registros de uma transferência compartilham
  o mesmo instante. A criação, o cancelamento e o atendimento de uma reserva
  também usam o mesmo instante em seu evento de histórico correspondente.
  Se o relógio falhar, a operação não altera saldos, reservas nem o histórico.
  Atendimento e cancelamento também são recusados se o relógio indicar um
  instante anterior à criação da reserva; a reserva permanece ativa.
  Cada evento de criação, atendimento ou cancelamento identifica a reserva
  pelo ID interno, mesmo quando referência, instante e quantidade coincidem.
  Use `estoque.historicoReserva(id)` para consultar a trilha dessa reserva,
  em ordem de registro. `evento.reservaId()` é nulo para movimentos sem
  reserva; o construtor anterior de `Evento` continua disponível para
  consumidores que representem registros legados sem esse ID.
  `relatorios.exportarEventosRastreaveisCsv()` acrescenta a coluna
  `reserva_id` ao CSV completo; os métodos anteriores preservam o cabeçalho.
  A identificação é local à instância e facilita reconciliação, não
  constitui backup durável. CSV legado não permite inferir IDs ausentes.
- Ajustes de inventário não podem reduzir o saldo abaixo das reservas ativas.
- Entradas em produtos e depósitos inativos são bloqueadas.
- O consumo de lotes usa validade crescente e rejeita retirada acima do saldo válido.
  No recebimento, a data usada para validar o vencimento e o horário gravado
  vêm do mesmo instante UTC. A validade e o histórico também usam um único
  instante UTC para todos os lotes de uma retirada. Se o relógio recuar,
  prévia e retirada não usam lotes cujo recebimento esteja depois desse
  instante. Se não houver outros lotes válidos suficientes, não há baixa
  parcial nem registro de saída.
  Os alertas `vencendoEm(dias)` e `vencidos()` usam um único instante UTC
  por consulta e ignoram lotes recebidos no futuro desse instante, inclusive
  após recuo de relógio no mesmo dia. O saldo físico e o histórico permanecem
  inalterados; os alertas não reconstruem um inventário histórico.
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
- Exportações CSV colocam campos entre aspas, duplicam aspas internas e mitigam fórmulas prefixando apóstrofo em células com sinais de fórmula, inclusive variantes de largura cheia e após espaços ou caracteres de formato Unicode. O valor cadastrado permanece intacto; importe como texto e revise dados não confiáveis, pois não há garantia para todos os leitores de planilhas.
- Eventos e snapshots retornados são imutáveis para os consumidores.
- Relatórios exigem a mesma instância de catálogo usada pelo estoque. Resumo,
  posições, reposição e Markdown combinam dados sob os monitores de estoque
  e catálogo, nessa ordem; o Markdown não combina indicadores e sugestões de
  instantes diferentes. A serialização do CSV de posições e do Markdown ocorre
  fora desses monitores, com valores já capturados. Não há transação com o
  módulo de lotes nem com o Oracle; duas chamadas separadas podem observar
  estados diferentes.
- Custos são decimais (`BigDecimal`), evitando arredondamento binário.

## Limitações importantes

**Os módulos `EstoqueLocalizado` e `LotesValidade` são independentes.** Para uma aplicação que use ambos, a sincronização transacional entre movimentos físicos e lotes deverá ser implementada em uma camada de aplicação; não presuma que o saldo de lotes se atualiza automaticamente quando um depósito recebe ou transfere itens.

O catálogo, os movimentos, as reservas e os lotes permanecem **em memória** e desaparecem ao encerrar o processo. Não há API HTTP, autenticação, interface, multiempresa nem persistência transacional do estoque; somente a captura explícita de uma posição (sem histórico nem IDs de reservas) pode ser persistida pelo adaptador Oracle opcional. Os serviços sincronizam operações dentro de cada instância, mas não oferecem transações distribuídas entre módulos. O valor de estoque é uma estimativa baseada no custo cadastrado, não uma avaliação contábil completa.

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


## Candidato interno e proteção de relatórios

O Markdown escapa HTML e sintaxe de links nos campos do catálogo, sem
modificar nomes ou dados originais. Use um renderizador seguro; isso não
constitui sanitização de HTML renderizado. Consulte o
[guia do candidato 0.1.0](docs/CANDIDATO.md) para gerar ZIP de fontes
reproduzível, testar o consumidor extraído e medir relatórios sem Oracle.
O empacotador recusa links físicos múltiplos, fontes acima de 2 MB e mudanças
detectáveis no conjunto durante a montagem. Valida o ZIP temporário antes
da publicação exclusiva, sem sobrescrever arquivos existentes. Use diretórios
de trabalho confiáveis e destino com suporte a hardlinks; não é snapshot atômico.
A licença autoral permanece indefinida; não é distribuição comercial.
