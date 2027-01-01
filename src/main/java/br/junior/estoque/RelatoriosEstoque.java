package br.junior.estoque;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.stream.Collectors;
import java.util.function.Supplier;
import java.util.List;
import java.util.Objects;

public final class RelatoriosEstoque {
    public record Reposicao(String sku, String nome, int minimo,
            int maximo, long disponivel, long sugerido, BigDecimal custoEstimado) { }

    public record Resumo(long produtosAtivos, long locaisAtivos,
            long unidadesFisicas, long unidadesReservadas, long unidadesDisponiveis,
            long reservasAtivas, BigDecimal valorEstoque, Instant geradoEm) { }

    /** Quantidades por SKU, sem misturar unidades nem expor nomes, locais ou valores. */
    public record ResumoProduto(String sku, CatalogoProdutos.Unidade unidade, boolean ativo,
            long fisico, long reservado, long disponivel) { }

    private final CatalogoProdutos catalogo;
    private final EstoqueLocalizado estoque;
    private final java.time.Clock clock;

    public RelatoriosEstoque(CatalogoProdutos catalogo, EstoqueLocalizado estoque) {
        this(catalogo, estoque, java.time.Clock.systemUTC());
    }

    public RelatoriosEstoque(CatalogoProdutos catalogo, EstoqueLocalizado estoque,
            java.time.Clock clock) {
        this.catalogo = Objects.requireNonNull(catalogo);
        this.estoque = Objects.requireNonNull(estoque);
        if (!estoque.usaCatalogo(catalogo))
            throw new IllegalArgumentException("O relatório deve usar o catálogo do estoque");
        this.clock = Objects.requireNonNull(clock);
    }

    // Mesma ordem das operações de estoque que consultam o catálogo.
    // Nenhuma consulta libera estes monitores antes de compor sua visão.
    private <T> T lerConsistente(Supplier<T> leitura) {
        synchronized (estoque) {
            synchronized (catalogo) {
                return leitura.get();
            }
        }
    }

    public Resumo resumo() {
        return lerConsistente(this::calcularResumo);
    }

    private Resumo calcularResumo() {
        var posicoes = estoque.listarPosicoes(null);
        long fisico = posicoes.stream().mapToLong(EstoqueLocalizado.Posicao::quantidadeFisica).sum();
        long reservado = posicoes.stream().mapToLong(EstoqueLocalizado.Posicao::quantidadeReservada).sum();
        BigDecimal valor = BigDecimal.ZERO;
        for (var posicao : posicoes) {
            var custo = catalogo.obterProduto(posicao.sku()).custoUnitario();
            valor = valor.add(custo.multiply(BigDecimal.valueOf(posicao.quantidadeFisica())));
        }
        return new Resumo(
                catalogo.listarProdutos(null, null, true).size(),
                estoque.listarLocais(true).size(),
                fisico, reservado, fisico - reservado,
                estoque.listarReservas(EstoqueLocalizado.EstadoReserva.ATIVA).size(),
                valor, clock.instant());
    }

    /** Visão consistente de todos os produtos, inclusive inativos e sem posições. */
    public List<ResumoProduto> resumoPorProduto() {
        return lerConsistente(() -> {
            // Aggregate once across locations; avoid scanning stock for each SKU.
            var totais = new HashMap<String, long[]>();
            for (var posicao : estoque.listarPosicoes(null)) {
                var total = totais.computeIfAbsent(posicao.sku(), sku -> new long[2]);
                total[0] = Math.addExact(total[0], posicao.quantidadeFisica());
                total[1] = Math.addExact(total[1], posicao.quantidadeReservada());
            }
            return catalogo.listarProdutos(null, null, null).stream().map(produto -> {
                var total = totais.get(produto.sku());
                long fisico = total == null ? 0 : total[0];
                long reservado = total == null ? 0 : total[1];
                return new ResumoProduto(produto.sku(), produto.unidade(), produto.ativo(),
                        fisico, reservado, fisico - reservado);
            }).toList();
        });
    }

    /** Quantidades agregadas por unidade de medida, sem identificadores de produto. */
    public record ResumoUnidade(CatalogoProdutos.Unidade unidade, long produtos,
            long ativos, long fisico, long reservado, long disponivel) { }

    /** Inclui produtos inativos e sem saldo; usa a visão imutável obtida em uma única leitura. */
    public List<ResumoUnidade> resumoPorUnidade() {
        var totais = new java.util.EnumMap<CatalogoProdutos.Unidade, long[]>(
                CatalogoProdutos.Unidade.class);
        for (var item : resumoPorProduto()) {
            var total = totais.computeIfAbsent(item.unidade(), unidade -> new long[4]);
            total[0] = Math.addExact(total[0], 1);
            if (item.ativo()) total[1] = Math.addExact(total[1], 1);
            total[2] = Math.addExact(total[2], item.fisico());
            total[3] = Math.addExact(total[3], item.reservado());
        }
        return totais.entrySet().stream().map(entrada -> {
            var total = entrada.getValue();
            return new ResumoUnidade(entrada.getKey(), total[0], total[1],
                    total[2], total[3], Math.subtractExact(total[2], total[3]));
        }).toList();
    }

    /** Exportação agregada, sem nomes, SKUs, locais, custos ou referências. */
    public String exportarResumoPorUnidadeCsv() {
        var linhas = new StringBuilder("unidade;produtos;ativos;fisico;reservado;disponivel\n");
        for (var item : resumoPorUnidade()) {
            linhas.append(item.unidade()).append(';')
                    .append(item.produtos()).append(';').append(item.ativos()).append(';')
                    .append(item.fisico()).append(';').append(item.reservado()).append(';')
                    .append(item.disponivel()).append('\n');
        }
        return linhas.toString();
    }

    public List<Reposicao> sugestoesReposicao() {
        return lerConsistente(this::calcularSugestoesReposicao);
    }

    private List<Reposicao> calcularSugestoesReposicao() {
        var produtos = catalogo.listarProdutos(null, null, true);
        if (produtos.isEmpty()) return List.of();

        var skus = produtos.stream().map(CatalogoProdutos.Produto::sku)
                .collect(Collectors.toSet());
        var disponivelPorSku = estoque.disponivelPorSku(skus);

        var sugestoes = new ArrayList<Reposicao>();
        for (var produto : produtos) {
            long disponivel = disponivelPorSku.getOrDefault(produto.sku(), 0L);
            if (disponivel >= produto.estoqueMinimo()) continue;
            long sugerido = Math.max(0, (long) produto.estoqueMaximo() - disponivel);
            sugestoes.add(new Reposicao(produto.sku(), produto.nome(),
                    produto.estoqueMinimo(), produto.estoqueMaximo(), disponivel,
                    sugerido, produto.custoUnitario().multiply(BigDecimal.valueOf(sugerido))));
        }
        return List.copyOf(sugestoes);
    }

    /** Totais sugeridos por unidade de medida, sem identificadores ou valores monetários. */
    public record ReposicaoUnidade(CatalogoProdutos.Unidade unidade, long produtos, long sugerido) { }

    /** Utiliza as mesmas regras da reposição detalhada e uma única visão consistente. */
    public List<ReposicaoUnidade> reposicaoPorUnidade() {
        return lerConsistente(() -> {
            var totais = new java.util.EnumMap<CatalogoProdutos.Unidade, long[]>(CatalogoProdutos.Unidade.class);
            for (var item : calcularSugestoesReposicao()) {
                var unidade = catalogo.obterProduto(item.sku()).unidade();
                var total = totais.computeIfAbsent(unidade, chave -> new long[2]);
                total[0] = Math.addExact(total[0], 1);
                total[1] = Math.addExact(total[1], item.sugerido());
            }
            return totais.entrySet().stream().map(e ->
                    new ReposicaoUnidade(e.getKey(), e.getValue()[0], e.getValue()[1])).toList();
        });
    }

    public String exportarReposicaoPorUnidadeCsv() {
        var linhas = new StringBuilder("unidade;produtos;sugerido\n");
        for (var item : reposicaoPorUnidade()) {
            linhas.append(item.unidade()).append(';').append(item.produtos()).append(';')
                    .append(item.sugerido()).append('\n');
        }
        return linhas.toString();
    }

    /** Contagem de registros de reserva, sem misturar unidades de medida. */
    public record ResumoReservas(long ativas, long atendidas, long canceladas) { }

    /**
     * Reconstrói a situação das reservas retidas até a referência inclusiva.
     * Reservas criadas posteriormente são ignoradas; finalizações posteriores
     * ainda eram ativas. Não reconstrói saldos históricos nem prevê operações.
     */
    public ResumoReservas resumoReservasEm(Instant referencia) {
        Objects.requireNonNull(referencia, "Referência obrigatória");
        // listarReservas captura uma lista imutável de registros imutáveis
        // sob o monitor do estoque; o catálogo não é necessário nesta visão.
        long ativas = 0, atendidas = 0, canceladas = 0;
        for (var reserva : estoque.listarReservas(null)) {
            if (reserva.criadaEm().isAfter(referencia)) continue;
            if (reserva.finalizadaEm() == null || reserva.finalizadaEm().isAfter(referencia)) {
                ativas++;
            } else {
                switch (reserva.estado()) {
                    case ATIVA -> ativas++;
                    case ATENDIDA -> atendidas++;
                    case CANCELADA -> canceladas++;
                }
            }
        }
        return new ResumoReservas(ativas, atendidas, canceladas);
    }

    /** CSV agregado de reservas, incluindo estados com zero registros. */
    public String exportarResumoReservasCsv(Instant referencia) {
        var resumo = resumoReservasEm(referencia);
        return "estado;reservas\nATIVA;" + resumo.ativas()
                + "\nATENDIDA;" + resumo.atendidas()
                + "\nCANCELADA;" + resumo.canceladas() + "\n";
    }

    public List<EstoqueLocalizado.Posicao> posicoesCriticas() {
        return lerConsistente(() -> estoque.listarPosicoes(null).stream()
                .filter(p -> {
                    var produto = catalogo.obterProduto(p.sku());
                    return produto.ativo() && p.disponivel() < produto.estoqueMinimo();
                })
                .sorted(Comparator.comparing(EstoqueLocalizado.Posicao::sku)
                        .thenComparing(EstoqueLocalizado.Posicao::local))
                .toList());
    }

    private static String csv(String texto) {
        if (texto == null) texto = "";
        // Some spreadsheet importers may ignore spacing or invisible format
        // characters. Guard the first significant character without changing
        // the stored value; keep the existing tab/CR prefix protection.
        int i = 0;
        while (i < texto.length()) {
            int c = texto.codePointAt(i);
            if (!Character.isWhitespace(c) && !Character.isSpaceChar(c)
                    && Character.getType(c) != Character.FORMAT) break;
            i += Character.charCount(c);
        }
        if ((!texto.isEmpty() && "\t\r".indexOf(texto.charAt(0)) >= 0)
                || (i < texto.length() && "=+-@＝＋－＠".indexOf(texto.codePointAt(i)) >= 0))
            texto = "'" + texto;
        return "\"" + texto.replace("\"", "\"\"") + "\"";
    }

    private record PosicaoComProduto(EstoqueLocalizado.Posicao posicao, CatalogoProdutos.Produto produto) { }

    public String exportarPosicoesCsv() {
        var posicoes = lerConsistente(() -> estoque.listarPosicoes(null).stream()
                .map(p -> new PosicaoComProduto(p, catalogo.obterProduto(p.sku())))
                .toList());
        var linhas = new StringBuilder();
        linhas.append("sku;produto;local;fisico;reservado;disponivel;custo_unitario\n");
        for (var item : posicoes) {
            var posicao = item.posicao();
            var produto = item.produto();
            linhas.append(csv(produto.sku())).append(';')
                    .append(csv(produto.nome())).append(';')
                    .append(csv(posicao.local())).append(';')
                    .append(posicao.quantidadeFisica()).append(';')
                    .append(posicao.quantidadeReservada()).append(';')
                    .append(posicao.disponivel()).append(';')
                    .append(produto.custoUnitario().toPlainString()).append('\n');
        }
        return linhas.toString();
    }

    public String exportarReposicaoCsv() {
        var linhas = new StringBuilder("sku;produto;minimo;maximo;disponivel;sugerido;custo_estimado\n");
        for (var reposicao : sugestoesReposicao()) {
            linhas.append(csv(reposicao.sku())).append(';')
                    .append(csv(reposicao.nome())).append(';')
                    .append(reposicao.minimo()).append(';')
                    .append(reposicao.maximo()).append(';')
                    .append(reposicao.disponivel()).append(';')
                    .append(reposicao.sugerido()).append(';')
                    .append(reposicao.custoEstimado().toPlainString()).append('\n');
        }
        return linhas.toString();
    }

    public String exportarEventosCsv() {
        return gerarEventosCsv(estoque.historico(null, null), false);
    }

    /** Exporta o recorte inclusivo, mantendo o cabeçalho e a ordem do histórico. */
    public String exportarEventosCsv(String sku, String local, Instant inicio, Instant fim) {
        return gerarEventosCsv(estoque.historicoNoPeriodo(sku, local, inicio, fim), false);
    }

    /** Contagem de registros por tipo no intervalo, sem identificar produto, local ou reserva. */
    public String exportarContagemEventosCsv(Instant inicio, Instant fim) {
        var contagens = new java.util.EnumMap<EstoqueLocalizado.TipoEvento, Long>(
                EstoqueLocalizado.TipoEvento.class);
        for (var evento : estoque.historicoNoPeriodo(null, null, inicio, fim)) {
            contagens.merge(evento.tipo(), 1L, Long::sum);
        }
        var linhas = new StringBuilder("tipo;eventos\n");
        for (var tipo : EstoqueLocalizado.TipoEvento.values()) {
            linhas.append(tipo).append(';').append(contagens.getOrDefault(tipo, 0L)).append('\n');
        }
        return linhas.toString();
    }

    /** Exporta a trilha correlacionável, acrescentando o ID da reserva ao CSV legado. */
    public String exportarEventosRastreaveisCsv() {
        return gerarEventosCsv(estoque.historico(null, null), true);
    }

    private String gerarEventosCsv(List<EstoqueLocalizado.Evento> eventos, boolean rastreavel) {
        var linhas = new StringBuilder();
        linhas.append("sequencia;quando;tipo;sku;local;quantidade;referencia;saldo_apos");
        if (rastreavel) linhas.append(";reserva_id");
        linhas.append('\n');
        for (var evento : eventos) {
            linhas.append(evento.sequencia()).append(';')
                    .append(evento.quando()).append(';')
                    .append(evento.tipo()).append(';')
                    .append(csv(evento.sku())).append(';')
                    .append(csv(evento.local())).append(';')
                    .append(evento.quantidade()).append(';')
                    .append(csv(evento.referencia())).append(';')
                    .append(evento.saldoApos());
            if (rastreavel) {
                linhas.append(';');
                if (evento.reservaId() != null) linhas.append(evento.reservaId());
            }
            linhas.append('\n');
        }
        return linhas.toString();
    }

    private record VisaoMarkdown(Resumo resumo, List<Reposicao> reposicao) { }

    public String relatorioMarkdown() {
        var visao = lerConsistente(() -> new VisaoMarkdown(calcularResumo(), calcularSugestoesReposicao()));
        var resumo = visao.resumo();
        var linhas = new StringBuilder("# Relatório de Estoque\n\n");
        linhas.append("Gerado em: ").append(resumo.geradoEm()).append("\n\n");
        linhas.append("- Produtos ativos: ").append(resumo.produtosAtivos()).append("\n");
        linhas.append("- Locais ativos: ").append(resumo.locaisAtivos()).append("\n");
        linhas.append("- Unidades físicas: ").append(resumo.unidadesFisicas()).append("\n");
        linhas.append("- Unidades reservadas: ").append(resumo.unidadesReservadas()).append("\n");
        linhas.append("- Unidades disponíveis: ").append(resumo.unidadesDisponiveis()).append("\n");
        linhas.append("- Valor estimado: ").append(resumo.valorEstoque()).append("\n\n");
        linhas.append("## Reposição sugerida\n\n");
        linhas.append("| SKU | Produto | Disponível | Repor | Custo estimado |\n");
        linhas.append("| --- | --- | ---: | ---: | ---: |\n");
        for (var reposicao : visao.reposicao()) {
            linhas.append("| ").append(escaparMarkdown(reposicao.sku()))
                    .append(" | ").append(escaparMarkdown(reposicao.nome()))
                    .append(" | ").append(reposicao.disponivel())
                    .append(" | ").append(reposicao.sugerido())
                    .append(" | ").append(reposicao.custoEstimado())
                    .append(" |\n");
        }
        return linhas.toString();
    }

    private static String escaparMarkdown(String texto) {
        var saida = new StringBuilder();
        for (int i = 0; i < texto.length(); i++) {
            char c = texto.charAt(i);
            switch (c) {
                case '&' -> saida.append("&amp;");
                case '<' -> saida.append("&lt;");
                case '>' -> saida.append("&gt;");
                case '\r', '\n' -> saida.append(' ');
                default -> {
                    if ("\\|[]()*_!`~".indexOf(c) >= 0) saida.append('\\');
                    saida.append(c);
                }
            }
        }
        return saida.toString();
    }
}
