# Engenharia reversa e estudo — Estoque Rastreável

## Objetivo e fluxo

Movimentos, reservas e estoque por localização. EstoqueService mantém os movimentos básicos. CatalogoProdutos e EstoqueLocalizado introduzem metadados e localização com histórico de eventos. As três transições das reservas gravam seu ID no evento para correlacionar referências repetidas; a exportação rastreável optativa preserva o contrato CSV legado.

**Tecnologias identificadas** · Java 17, Maven e JDBC (Oracle opcional).

**Revisão de base** · `447dad26be70`, com atualização da auditoria de catálogo.

## Mapa do código

| Caminho | Papel de leitura | Símbolos selecionados |
| --- | --- | --- |
| [src/main/java/br/junior/estoque/CatalogoProdutos.java](../src/main/java/br/junior/estoque/CatalogoProdutos.java) | Implementação | `CatalogoProdutos`, `Unidade`, `Produto`, `Fornecedor`, `AlteracaoCatalogo`, `prepararAuditoria`, `precisaRepor`, `quantidadeSugerida`, `validarCodigo`, `validarCaracteresTexto`, `validarFiltro` |
| [src/main/java/br/junior/estoque/EstoqueLocalizado.java](../src/main/java/br/junior/estoque/EstoqueLocalizado.java) | Implementação | `EstoqueLocalizado`, `Local`, `Posicao`, `EstadoReserva`, `Reserva`, `TipoEvento`, `Evento`, `historicoReserva`, `Chave`, `exigirQuantidade` |
| [src/main/java/br/junior/estoque/EstoqueService.java](../src/main/java/br/junior/estoque/EstoqueService.java) | Implementação | `EstoqueService`, `movimentar`, `registrarEntrada`, `registrarSaida`, `saldo`, `historico` |
| [src/main/java/br/junior/estoque/LotesValidade.java](../src/main/java/br/junior/estoque/LotesValidade.java) | Implementação | `LotesValidade`, `Lote`, `ConsumoLote`, `Chave`, `vencido`, `venceAte`, `hoje`, `chave`, `receber` |
| [src/main/java/br/junior/estoque/Movimentacao.java](../src/main/java/br/junior/estoque/Movimentacao.java) | Implementação | `Movimentacao`, `TipoMovimento` |
| [src/main/java/br/junior/estoque/RelatoriosEstoque.java](../src/main/java/br/junior/estoque/RelatoriosEstoque.java) | Implementação | `RelatoriosEstoque`, `Reposicao`, `Resumo`, `ResumoProduto`, `resumo`, `resumoPorProduto`, `sugestoesReposicao`, `posicoesCriticas`, `csv`, `exportarPosicoesCsv`, `exportarEventosCsv`, `exportarEventosRastreaveisCsv` |
| [src/main/java/br/junior/estoque/SnapshotPosicaoOracle.java](../src/main/java/br/junior/estoque/SnapshotPosicaoOracle.java) | Persistência opcional | `Captura`, `registrar`, `consultar` |

Cada alteração no catálogo prepara a auditoria antes da mutação, evitando
que uma falha de relógio deixe o estado alterado sem o evento correspondente.
Os filtros de termo e categoria reutilizam a validação de caracteres do cadastro
antes de remover espaços, evitando que controles sejam interpretados como filtros
ausentes. Filtros nulos/vazios/espaços comuns permanecem opcionais.

O relatório usa o catálogo associado ao estoque, não um cadastro paralelo
com os mesmos SKUs. As consultas que cruzam essas estruturas mantêm a ordem
de aquisição dos monitores (estoque e, após, catálogo) já usada no domínio.
As posições e seus metadados são copiados para a exportação, e resumo e
reposição são calculados juntos para o Markdown. O resumo por SKU agrega as posições em uma passagem e inclui produtos zerados e inativos, distinguindo as unidades de medida. Isso evita divergências
durante alterações concorrentes, mas não fornece transações distribuídas
ou persistência. Não adquira manualmente esses monitores em ordem inversa.

## Configuração e referências

Ambiente e dependências: [pom.xml](../pom.xml).

Referências existentes: [docs/GUIA_DE_VALIDACAO.md](GUIA_DE_VALIDACAO.md).

## Roteiro de estudo e desenvolvimento

1. Comece pelo fluxo descrito acima e localize seus pontos de entrada no mapa. Acompanhe uma entrada válida até a transformação ou a resposta.
2. Abra um teste relacionado ao fluxo e descreva qual regra ele protege. Compare o tratamento esperado para entradas válidas, inválidas e nos limites.
3. Ao adicionar uma regra, determine qual módulo controla o dado e cubra o caso nesse nível. Em seguida, confira o efeito no comando, na API ou na interface de entrada.

**Pergunta de entrevista**

Qual invariante deve ligar saldo físico, quantidade reservada e estoque disponível?

## Testes versionados

Arquivos para começar a leitura dos cenários de teste: [src/test/java/br/junior/estoque/CatalogoProdutosTest.java](../src/test/java/br/junior/estoque/CatalogoProdutosTest.java), [src/test/java/br/junior/estoque/EstoqueLocalizadoTest.java](../src/test/java/br/junior/estoque/EstoqueLocalizadoTest.java), [src/test/java/br/junior/estoque/EstoqueServiceConcorrenciaTest.java](../src/test/java/br/junior/estoque/EstoqueServiceConcorrenciaTest.java), [src/test/java/br/junior/estoque/EstoqueServiceTest.java](../src/test/java/br/junior/estoque/EstoqueServiceTest.java), [src/test/java/br/junior/estoque/LotesValidadeTest.java](../src/test/java/br/junior/estoque/LotesValidadeTest.java), [src/test/java/br/junior/estoque/RelatoriosEstoqueTest.java](../src/test/java/br/junior/estoque/RelatoriosEstoqueTest.java).

Os comandos e versões de runtime usados no CI ficam em [.github/workflows/ci.yml](../.github/workflows/ci.yml).

[Voltar ao README](../README.md).

### Agregação por unidade

`resumoPorUnidade()` deriva da lista imutável de `resumoPorProduto()`, capturada sob os monitores do estoque e catálogo. A consolidação linear usa `EnumMap` e aritmética exata de `long`; a ordem é a da enumeração. As quantidades seguem a unidade atualmente cadastrada, sem conversão. A exportação é somente leitura e omite identificadores.

A reposição por unidade usa as regras de reposição detalhada sob os mesmos monitores, consulta a unidade atual de cada SKU e consolida as sugestões com soma exata de long. O CSV agregado omite identificadores e custos e não executa pedidos.

A situação histórica de reservas é calculada pela comparação inclusiva de criação e finalização com um Instant de referência, sobre uma única lista imutável de reservas retidas. O CSV apresenta apenas contagens por estado, sem somar quantidades de unidades distintas e sem modificar a trilha. Não reconstrói estoque histórico.
