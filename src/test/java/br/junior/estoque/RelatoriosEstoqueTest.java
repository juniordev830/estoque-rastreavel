package br.junior.estoque;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RelatoriosEstoqueTest {
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-11-08T12:00:00Z"), ZoneOffset.UTC);
    private CatalogoProdutos catalogo;
    private EstoqueLocalizado estoque;
    private RelatoriosEstoque relatorios;

    @BeforeEach void preparar() {
        catalogo = new CatalogoProdutos(CLOCK);
        catalogo.cadastrarProduto("A", "Teclado", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 5, 20, new BigDecimal("10.50"));
        catalogo.cadastrarProduto("B", "Mouse", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 2, 10, new BigDecimal("5.00"));
        estoque = new EstoqueLocalizado(catalogo, CLOCK);
        estoque.cadastrarLocal("L1", "Depósito");
        estoque.cadastrarLocal("L2", "Loja");
        relatorios = new RelatoriosEstoque(catalogo, estoque, CLOCK);
    }

    @Test void recusaCatalogoDiferenteDoEstoqueMesmoComSkuIgual() {
        var outro = new CatalogoProdutos(CLOCK);
        outro.cadastrarProduto("A", "Item de outro catálogo", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 5, 20, new BigDecimal("900.00"));
        estoque.receber("A", "L1", 10, "NF");
        assertThrows(IllegalArgumentException.class, () -> new RelatoriosEstoque(outro, estoque, CLOCK));
    }

    @Test void resumoPreservaInvarianteDeReservasEmConcorrencia() throws Exception {
        estoque.receber("A", "L1", 10, "NF");
        var inicio = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var escritor = pool.submit(() -> {
                inicio.await();
                for (int i = 0; i < 1000; i++) {
                    var reserva = estoque.reservar("A", "L1", 1, "PED");
                    estoque.cancelarReserva(reserva.id());
                }
                return null;
            });
            var leitor = pool.submit(() -> {
                inicio.await();
                for (int i = 0; i < 1000; i++) {
                    var resumo = relatorios.resumo();
                    assertEquals(resumo.reservasAtivas(), resumo.unidadesReservadas(),
                            "cada reserva ativa desse cenário possui exatamente uma unidade");
                    assertEquals(10 - resumo.unidadesReservadas(), resumo.unidadesDisponiveis());
                }
                return null;
            });
            inicio.countDown();
            escritor.get(20, java.util.concurrent.TimeUnit.SECONDS);
            leitor.get(20, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void markdownNaoMisturaResumoComReposicaoDeOutroEstado() throws Exception {
        estoque.receber("A", "L1", 10, "NF");
        var inicio = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var escritor = pool.submit(() -> {
                inicio.await();
                for (int i = 0; i < 1000; i++) {
                    var reserva = estoque.reservar("A", "L1", 8, "PED");
                    estoque.cancelarReserva(reserva.id());
                }
                return null;
            });
            var leitor = pool.submit(() -> {
                inicio.await();
                for (int i = 0; i < 1000; i++) {
                    String markdown = relatorios.relatorioMarkdown();
                    boolean necessitaRepor = markdown.contains("Unidades disponíveis: 2\n");
                    assertEquals(necessitaRepor, markdown.contains("| A | Teclado | 2 | 18 |"));
                }
                return null;
            });
            inicio.countDown();
            escritor.get(20, java.util.concurrent.TimeUnit.SECONDS);
            leitor.get(20, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void csvRepeteMetadadosDoMesmoSkuMesmoComAtualizacoes() throws Exception {
        estoque.receber("A", "L1", 10, "NF");
        estoque.receber("A", "L2", 1, "NF");
        var inicio = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var escritor = pool.submit(() -> {
                inicio.await();
                for (int i = 0; i < 1000; i++) {
                    catalogo.atualizarProduto("A", "Versao " + i, "TI",
                            CatalogoProdutos.Unidade.UNIDADE, 5, 20, BigDecimal.valueOf(i));
                }
                return null;
            });
            var leitor = pool.submit(() -> {
                inicio.await();
                for (int i = 0; i < 1000; i++) {
                    var linhas = relatorios.exportarPosicoesCsv().lines().toList();
                    var l1 = linhas.get(1).split(";");
                    var l2 = linhas.get(2).split(";");
                    assertEquals(l1[1], l2[1], "nome do SKU deve ser consistente entre depósitos");
                    assertEquals(l1[6], l2[6], "custo do SKU deve ser consistente entre depósitos");
                }
                return null;
            });
            inicio.countDown();
            escritor.get(20, java.util.concurrent.TimeUnit.SECONDS);
            leitor.get(20, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void exportaReposicaoComReservasECamposProtegidos() {
        catalogo.cadastrarProduto("C", "=Peça; \"especial\"", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 3, 9, new BigDecimal("1.25"));
        estoque.receber("A", "L1", 6, "NF");
        estoque.reservar("A", "L1", 3, "PED");
        estoque.receber("B", "L2", 2, "NF");
        assertEquals("sku;produto;minimo;maximo;disponivel;sugerido;custo_estimado\n"
                + "\"A\";\"Teclado\";5;20;3;17;178.50\n"
                + "\"C\";\"'=Peça; \"\"especial\"\"\";3;9;0;9;11.25\n",
                relatorios.exportarReposicaoCsv());
        assertEquals(3, estoque.listarPosicoes(null).stream()
                .filter(p -> p.sku().equals("A")).findFirst().orElseThrow().disponivel());
    }

    @Test void csvProtegePrefixosDeFormulaAposEspacosEFormatosUnicodeSemAlterarDados() {
        String[] textos = {"\u00A0=1+2", "\u200B+3", "\u2060@x", "\uFEFF-1", "＝1"};
        for (int i = 0; i < textos.length; i++) {
            String sku = "F" + i;
            String texto = textos[i];
            catalogo.cadastrarProduto(sku, texto, "Teste",
                    CatalogoProdutos.Unidade.UNIDADE, 2, 10, BigDecimal.ONE);
            estoque.receber(sku, "L1", 1, texto);
            String protegido = "\"'" + texto + "\"";
            assertTrue(relatorios.exportarPosicoesCsv().contains(protegido));
            assertTrue(relatorios.exportarReposicaoCsv().contains(protegido));
            assertTrue(relatorios.exportarEventosCsv().contains(protegido));
            assertEquals(texto, catalogo.obterProduto(sku).nome());
            assertEquals(texto, estoque.historico(sku, "L1").get(0).referencia());
        }
        catalogo.cadastrarProduto("VALIDO", "Texto\u200D👩‍🔧", "Teste",
                CatalogoProdutos.Unidade.UNIDADE, 2, 10, BigDecimal.ONE);
        estoque.receber("VALIDO", "L1", 1, "Texto legítimo");
        assertTrue(relatorios.exportarPosicoesCsv().contains("\"Texto\u200D👩‍🔧\""));
    }

    @Test void exportaApenasCabecalhoQuandoNaoHaReposicao() {
        estoque.receber("A", "L1", 5, "NF");
        catalogo.alterarAtivo("B", false);
        assertEquals("sku;produto;minimo;maximo;disponivel;sugerido;custo_estimado\n",
                relatorios.exportarReposicaoCsv());
    }

    @Test void exportaSomenteOsEventosNoPeriodoESkuELocal() {
        estoque.receber("A", "L1", 6, "NF-A");
        estoque.receber("A", "L2", 2, "NF-B");
        estoque.receber("B", "L1", 4, "NF-C");
        var instante = CLOCK.instant();
        var completo = relatorios.exportarEventosCsv();
        var isolado = relatorios.exportarEventosCsv("a", "l1", instante, instante);
        assertEquals(2, isolado.lines().count());
        assertTrue(isolado.contains("NF-A"));
        assertFalse(isolado.contains("NF-B"));
        assertFalse(isolado.contains("NF-C"));
        assertEquals(completo, relatorios.exportarEventosCsv(null, null, instante, instante));
        assertEquals(1, relatorios.exportarEventosCsv(null, null,
                instante.minusSeconds(1), instante.minusSeconds(1)).lines().count());
        assertThrows(IllegalArgumentException.class,
                () -> relatorios.exportarEventosCsv(null, null, instante, instante.minusSeconds(1)));
        assertEquals(completo, relatorios.exportarEventosCsv());
    }

    @Test void exportaContagemPorTipoSemIdentificarProdutosLocaisOuReferencias() {
        estoque.receber("A", "L1", 6, "NF-FICTICIA");
        estoque.transferir("A", "L1", "L2", 2, "TRANSF-FICTICIA");
        var reserva = estoque.reservar("A", "L2", 1, "PED-FICTICIO");
        estoque.cancelarReserva(reserva.id());
        var antes = estoque.historico(null, null);
        var instante = CLOCK.instant();
        assertEquals("tipo;eventos\nENTRADA;1\nSAIDA;0\nTRANSFERENCIA_ORIGEM;1\n"
                + "TRANSFERENCIA_DESTINO;1\nRESERVA;1\nATENDIMENTO;0\nCANCELAMENTO;1\nAJUSTE;0\n",
                relatorios.exportarContagemEventosCsv(instante, instante));
        assertEquals("tipo;eventos\nENTRADA;0\nSAIDA;0\nTRANSFERENCIA_ORIGEM;0\n"
                + "TRANSFERENCIA_DESTINO;0\nRESERVA;0\nATENDIMENTO;0\nCANCELAMENTO;0\nAJUSTE;0\n",
                relatorios.exportarContagemEventosCsv(instante.minusSeconds(1), instante.minusSeconds(1)));
        assertThrows(IllegalArgumentException.class,
                () -> relatorios.exportarContagemEventosCsv(instante, instante.minusNanos(1)));
        assertThrows(IllegalArgumentException.class,
                () -> relatorios.exportarContagemEventosCsv(null, instante));
        assertEquals(antes, estoque.historico(null, null));
        assertEquals(4, estoque.consultar("A", "L1").quantidadeFisica());
        assertEquals(2, estoque.consultar("A", "L2").disponivel());
    }

    @Test void csvRastreavelPreservaCsvLegadoEIdentificaReservas() {
        estoque.receber("A", "L1", 6, "NF");
        var primeira = estoque.reservar("A", "L1", 2, "PED");
        var segunda = estoque.reservar("A", "L1", 2, "PED");
        estoque.cancelarReserva(segunda.id());
        estoque.atenderReserva(primeira.id());

        var legado = relatorios.exportarEventosCsv().lines().toList();
        var auditavel = relatorios.exportarEventosRastreaveisCsv().lines().toList();
        assertEquals(legado.size(), auditavel.size());
        var ids = java.util.List.of("reserva_id", "", "1", "2", "2", "1");
        for (int i = 0; i < legado.size(); i++)
            assertEquals(legado.get(i) + ";" + ids.get(i), auditavel.get(i));
        assertEquals(legado, relatorios.exportarEventosCsv().lines().toList());
    }

    @Test void resumoVazioTemZeroUnidades() {
        var r = relatorios.resumo();
        assertEquals(2, r.produtosAtivos());
        assertEquals(2, r.locaisAtivos());
        assertEquals(0, r.unidadesFisicas());
        assertEquals(0, r.unidadesReservadas());
        assertEquals(BigDecimal.ZERO, r.valorEstoque());
        assertEquals(CLOCK.instant(), r.geradoEm());
    }

    @Test void resumoSomaEstoqueDosLocais() {
        estoque.receber("A", "L1", 10, "NF");
        estoque.receber("A", "L2", 5, "NF");
        estoque.receber("B", "L1", 2, "NF");
        var r = relatorios.resumo();
        assertEquals(17, r.unidadesFisicas());
        assertEquals(0, r.unidadesReservadas());
        assertEquals(0, new BigDecimal("167.50").compareTo(r.valorEstoque()));
    }

    @Test void resumoDescontaReservasDoDisponivel() {
        estoque.receber("A", "L1", 10, "NF");
        estoque.reservar("A", "L1", 4, "PED");
        var r = relatorios.resumo();
        assertEquals(10, r.unidadesFisicas());
        assertEquals(4, r.unidadesReservadas());
        assertEquals(6, r.unidadesDisponiveis());
        assertEquals(1, r.reservasAtivas());
    }

    @Test void resumoDesconsideraReservaCancelada() {
        estoque.receber("A", "L1", 10, "NF");
        var reserva = estoque.reservar("A", "L1", 4, "PED");
        estoque.cancelarReserva(reserva.id());
        assertEquals(0, relatorios.resumo().reservasAtivas());
        assertEquals(10, relatorios.resumo().unidadesDisponiveis());
    }

    @Test void sugereReposicaoDeProdutosAbaixoDoMinimo() {
        estoque.receber("A", "L1", 2, "NF");
        estoque.receber("B", "L1", 3, "NF");
        var sugestoes = relatorios.sugestoesReposicao();
        assertEquals(1, sugestoes.size());
        assertEquals("A", sugestoes.get(0).sku());
        assertEquals(18, sugestoes.get(0).sugerido());
        assertEquals(0, new BigDecimal("189.00")
                .compareTo(sugestoes.get(0).custoEstimado()));
    }

    @Test void reservaPodeDispararReposicao() {
        estoque.receber("A", "L1", 6, "NF");
        estoque.receber("B", "L1", 2, "NF");
        estoque.reservar("A", "L1", 3, "PED");
        assertEquals(1, relatorios.sugestoesReposicao().size());
        assertEquals(17, relatorios.sugestoesReposicao().get(0).sugerido());
    }

    @Test void produtoInativoNaoEntraEmReposicao() {
        catalogo.alterarAtivo("A", false);
        assertEquals(1, relatorios.sugestoesReposicao().size());
        assertEquals("B", relatorios.sugestoesReposicao().get(0).sku());
    }

    @Test void reposicaoAgregaLocaisDescontaReservasEPreservaProdutosSemSaldo() {
        catalogo.cadastrarProduto("C", "Monitor", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 3, 9, new BigDecimal("1.00"));
        estoque.receber("A", "L1", 3, "NF");
        estoque.receber("A", "L2", 4, "NF");
        estoque.reservar("A", "L2", 3, "PED");
        estoque.receber("B", "L1", 4, "NF");
        catalogo.alterarAtivo("B", false);

        var lista = relatorios.sugestoesReposicao();
        assertEquals(2, lista.size());
        assertEquals("A", lista.get(0).sku());
        assertEquals(4, lista.get(0).disponivel());
        assertEquals(16, lista.get(0).sugerido());
        assertEquals("C", lista.get(1).sku());
        assertEquals(0, lista.get(1).disponivel());
        assertEquals(9, lista.get(1).sugerido());
    }

    @Test void somaDisponivelMaiorQueLimiteInteiroNaoGeraReposicao() {
        estoque.receber("A", "L1", Integer.MAX_VALUE, "NF");
        estoque.receber("A", "L2", Integer.MAX_VALUE, "NF");
        estoque.receber("B", "L1", 2, "NF");
        assertTrue(relatorios.sugestoesReposicao().isEmpty());
    }

    @Test void posicoesCriticasConsideramDisponibilidade() {
        estoque.receber("A", "L1", 10, "NF");
        estoque.reservar("A", "L1", 8, "PED");
        estoque.receber("B", "L1", 3, "NF");
        assertEquals(1, relatorios.posicoesCriticas().size());
        assertEquals("A", relatorios.posicoesCriticas().get(0).sku());
    }

    @Test void csvDePosicoesTemCabecalhoEDados() {
        estoque.receber("A", "L1", 5, "NF");
        var csv = relatorios.exportarPosicoesCsv();
        assertTrue(csv.startsWith("sku;produto;local;fisico;reservado;disponivel"));
        assertTrue(csv.contains("\"A\";\"Teclado\";\"L1\";5;0;5;10.50"));
    }

    @Test void csvDeEventosContemMovimentacoes() {
        estoque.receber("A", "L1", 5, "NF-1");
        estoque.retirar("A", "L1", 2, "VENDA");
        var csv = relatorios.exportarEventosCsv();
        assertTrue(csv.contains("ENTRADA"));
        assertTrue(csv.contains("SAIDA"));
        assertTrue(csv.contains("\"NF-1\""));
        assertTrue(csv.contains(";3\n"));
    }

    @Test void controlesBidirecionaisNaoAlteramCatalogoOuEstoque() {
        estoque.receber("A", "L1", 5, "ENTRADA FICTÍCIA");
        var produto = catalogo.obterProduto("A");
        var auditoria = catalogo.auditoria();
        var historico = estoque.historico(null, null);
        var csv = relatorios.exportarEventosCsv();
        var markdown = relatorios.relatorioMarkdown();
        for (int ponto : new int[]{0x061C, 0x200E, 0x200F, 0x202A, 0x202B, 0x202C,
                0x202D, 0x202E, 0x2066, 0x2067, 0x2068, 0x2069}) {
            var ambíguo = "Fictício" + Character.toString(ponto) + "123";
            assertThrows(IllegalArgumentException.class, () -> catalogo.atualizarProduto("A",
                    ambíguo, "TI", CatalogoProdutos.Unidade.UNIDADE, 5, 20, BigDecimal.ONE));
            assertThrows(IllegalArgumentException.class, () -> estoque.receber("A", "L1", 1, ambíguo));
            assertEquals(produto, catalogo.obterProduto("A"));
            assertEquals(auditoria, catalogo.auditoria());
            assertEquals(historico, estoque.historico(null, null));
            assertEquals(5, estoque.saldoTotal("A"));
            assertEquals(csv, relatorios.exportarEventosCsv());
            assertEquals(markdown, relatorios.relatorioMarkdown());
        }
        var legítimo = "وثيقة 👩‍💻";
        catalogo.atualizarProduto("A", legítimo, "TI",
                CatalogoProdutos.Unidade.UNIDADE, 5, 20, BigDecimal.ONE);
        estoque.receber("A", "L1", 1, legítimo);
        assertEquals(legítimo, catalogo.obterProduto("A").nome());
        assertTrue(relatorios.exportarPosicoesCsv().contains(legítimo));
        assertTrue(relatorios.exportarEventosCsv().contains(legítimo));
    }

    @Test void csvProtegeFormulaNaReferencia() {
        estoque.receber("A", "L1", 5, "=2+2");
        assertTrue(relatorios.exportarEventosCsv().contains("\"'=2+2\""));
    }

    @Test void csvEscapaAspasNaReferencia() {
        estoque.receber("A", "L1", 5, "NF \"123\"");
        assertTrue(relatorios.exportarEventosCsv().contains("\"NF \"\"123\"\"\""));
    }

    @Test void markdownTemIndicadoresEReposicao() {
        estoque.receber("A", "L1", 2, "NF");
        var texto = relatorios.relatorioMarkdown();
        assertTrue(texto.contains("# Relatório de Estoque"));
        assertTrue(texto.contains("Unidades físicas: 2"));
        assertTrue(texto.contains("| A | Teclado | 2 | 18 |"));
    }

    @Test void markdownEscapaSeparadoresDoNome() {
        catalogo.atualizarProduto("A", "Teclado | Especial", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 5, 20, new BigDecimal("10.50"));
        assertTrue(relatorios.relatorioMarkdown().contains("Teclado \\| Especial"));
    }

    @Test void markdownNaoInterpretaHtmlOuLinksDoCatalogo() {
        var nome = "<img src=x> [link](https://example.invalid) & *nome*";
        catalogo.atualizarProduto("A", nome, "TI",
                CatalogoProdutos.Unidade.UNIDADE, 5, 20, new BigDecimal("10.50"));
        var texto = relatorios.relatorioMarkdown();
        assertFalse(texto.contains("<img"));
        assertFalse(texto.contains("[link]("));
        assertTrue(texto.contains("&lt;img src=x&gt;"));
        assertTrue(texto.contains("&amp;"));
        assertEquals(nome, catalogo.obterProduto("A").nome());
    }

    @Test void relatorioNaoAlteraEstoque() {
        estoque.receber("A", "L1", 10, "NF");
        relatorios.resumo();
        relatorios.sugestoesReposicao();
        relatorios.exportarPosicoesCsv();
        relatorios.exportarEventosCsv();
        relatorios.relatorioMarkdown();
        assertEquals(10, estoque.saldoTotal("A"));
        assertEquals(1, estoque.historico(null, null).size());
    }

    @Test void reposicaoZeraQuandoDisponivelIgualaMinimo() {
        estoque.receber("A", "L1", 5, "NF");
        estoque.receber("B", "L1", 2, "NF");
        assertTrue(relatorios.sugestoesReposicao().isEmpty());
    }
    @Test void resumoPorProdutoPreservaUnidadeEConsolidaLocaisSemMisturarSkus() {
        catalogo.cadastrarProduto("C", "Item fictício", "Teste",
                CatalogoProdutos.Unidade.LITRO, 1, 10, BigDecimal.ONE);
        estoque.receber("A", "L1", Integer.MAX_VALUE, "NF");
        estoque.receber("A", "L2", Integer.MAX_VALUE, "NF");
        estoque.reservar("A", "L2", 3, "PED");
        estoque.receber("B", "L1", 2, "NF");
        catalogo.alterarAtivo("B", false);
        var antes = estoque.historico(null, null);
        var lista = relatorios.resumoPorProduto();
        assertEquals(java.util.List.of("A", "B", "C"),
                lista.stream().map(RelatoriosEstoque.ResumoProduto::sku).toList());
        assertEquals(new RelatoriosEstoque.ResumoProduto("A", CatalogoProdutos.Unidade.UNIDADE,
                true, 4294967294L, 3, 4294967291L), lista.get(0));
        assertEquals(new RelatoriosEstoque.ResumoProduto("B", CatalogoProdutos.Unidade.UNIDADE,
                false, 2, 0, 2), lista.get(1));
        assertEquals(new RelatoriosEstoque.ResumoProduto("C", CatalogoProdutos.Unidade.LITRO,
                true, 0, 0, 0), lista.get(2));
        assertThrows(UnsupportedOperationException.class, () -> lista.clear());
        assertEquals(antes, estoque.historico(null, null));
        assertEquals(3, estoque.consultar("A", "L2").quantidadeReservada());
    }

    @Test void resumoPorProdutoEhVazioSemCatalogoEPermaneceEstavelAposMovimento() {
        var vazio = new CatalogoProdutos(CLOCK);
        assertTrue(new RelatoriosEstoque(vazio, new EstoqueLocalizado(vazio, CLOCK), CLOCK)
                .resumoPorProduto().isEmpty());
        estoque.receber("A", "L1", 4, "NF");
        var anterior = relatorios.resumoPorProduto();
        estoque.retirar("A", "L1", 2, "SAIDA");
        assertEquals(4, anterior.get(0).fisico());
        assertEquals(2, relatorios.resumoPorProduto().get(0).fisico());
    }

    @Test void resumoPorProdutoMantemTotalDuranteTransferenciasConcorrentes() throws Exception {
        estoque.receber("A", "L1", 100, "NF");
        var inicio = new java.util.concurrent.CountDownLatch(1);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var escritor = pool.submit(() -> {
                inicio.await();
                for (int i = 0; i < 1000; i++) {
                    estoque.transferir("A", "L1", "L2", 1, "T");
                    estoque.transferir("A", "L2", "L1", 1, "T");
                }
                return null;
            });
            var leitor = pool.submit(() -> {
                inicio.await();
                for (int i = 0; i < 1000; i++) {
                    var linha = relatorios.resumoPorProduto().get(0);
                    assertEquals(100, linha.fisico());
                    assertEquals(0, linha.reservado());
                    assertEquals(100, linha.disponivel());
                }
                return null;
            });
            inicio.countDown();
            escritor.get(20, java.util.concurrent.TimeUnit.SECONDS);
            leitor.get(20, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }
    @Test void resumoPorUnidadeSeparaMedidasIncluiInativosSemDivulgarSku() {
        catalogo.cadastrarProduto("LITROS", "Segredo fictício", "Teste",
                CatalogoProdutos.Unidade.LITRO, 1, 10, BigDecimal.ONE);
        catalogo.cadastrarProduto("CAIXAS", "Caixa vazia", "Teste",
                CatalogoProdutos.Unidade.CAIXA, 0, 10, BigDecimal.ONE);
        estoque.receber("A", "L1", Integer.MAX_VALUE, "NF");
        estoque.receber("A", "L2", Integer.MAX_VALUE, "NF");
        estoque.reservar("A", "L1", 3, "PED");
        estoque.receber("B", "L1", 2, "NF");
        catalogo.alterarAtivo("B", false);
        estoque.receber("LITROS", "L1", 7, "NF");
        var antes = estoque.historico(null, null);
        var resumo = relatorios.resumoPorUnidade();
        assertEquals(java.util.List.of(
                new RelatoriosEstoque.ResumoUnidade(CatalogoProdutos.Unidade.UNIDADE, 2, 1, 4294967296L, 3, 4294967293L),
                new RelatoriosEstoque.ResumoUnidade(CatalogoProdutos.Unidade.CAIXA, 1, 1, 0, 0, 0),
                new RelatoriosEstoque.ResumoUnidade(CatalogoProdutos.Unidade.LITRO, 1, 1, 7, 0, 7)), resumo);
        assertEquals("unidade;produtos;ativos;fisico;reservado;disponivel\nUNIDADE;2;1;4294967296;3;4294967293\nCAIXA;1;1;0;0;0\nLITRO;1;1;7;0;7\n",
                relatorios.exportarResumoPorUnidadeCsv());
        assertThrows(UnsupportedOperationException.class, () -> resumo.clear());
        assertEquals(antes, estoque.historico(null, null));
        estoque.retirar("LITROS", "L1", 1, "SAIDA");
        assertEquals(7, resumo.get(2).fisico());
        assertEquals(6, relatorios.resumoPorUnidade().get(2).fisico());
    }

    @Test void resumoPorUnidadeVazioTemSomenteCabecalho() {
        var vazio = new CatalogoProdutos(CLOCK);
        var relatorio = new RelatoriosEstoque(vazio, new EstoqueLocalizado(vazio, CLOCK), CLOCK);
        assertTrue(relatorio.resumoPorUnidade().isEmpty());
        assertEquals("unidade;produtos;ativos;fisico;reservado;disponivel\n",
                relatorio.exportarResumoPorUnidadeCsv());
    }
    @Test void reposicaoPorUnidadeRespeitaReservasMinimoEInativos() {
        catalogo.cadastrarProduto("C", "Item fictício", "Teste",
                CatalogoProdutos.Unidade.LITRO, 3, 12, BigDecimal.ONE);
        catalogo.cadastrarProduto("D", "Inativo", "Teste",
                CatalogoProdutos.Unidade.LITRO, 5, 20, BigDecimal.ONE);
        catalogo.alterarAtivo("D", false);
        estoque.receber("A", "L1", 5, "NF");
        estoque.reservar("A", "L1", 1, "PED");
        estoque.receber("B", "L2", 2, "NF");
        var antes = estoque.historico(null, null);
        var resumo = relatorios.reposicaoPorUnidade();
        assertEquals(java.util.List.of(
                new RelatoriosEstoque.ReposicaoUnidade(CatalogoProdutos.Unidade.UNIDADE, 1, 16),
                new RelatoriosEstoque.ReposicaoUnidade(CatalogoProdutos.Unidade.LITRO, 1, 12)), resumo);
        assertEquals("unidade;produtos;sugerido\nUNIDADE;1;16\nLITRO;1;12\n",
                relatorios.exportarReposicaoPorUnidadeCsv());
        assertThrows(UnsupportedOperationException.class, resumo::clear);
        assertEquals(antes, estoque.historico(null, null));
        estoque.receber("A", "L1", 1, "NF");
        assertEquals(16, resumo.get(0).sugerido());
        assertEquals(1, relatorios.reposicaoPorUnidade().size());
    }

    @Test void reposicaoPorUnidadeVaziaQuandoNenhumProdutoAbaixoDoMinimo() {
        estoque.receber("A", "L1", 5, "NF");
        estoque.receber("B", "L2", 2, "NF");
        assertTrue(relatorios.reposicaoPorUnidade().isEmpty());
        assertEquals("unidade;produtos;sugerido\n", relatorios.exportarReposicaoPorUnidadeCsv());
    }
    @Test void reposicaoPorUnidadeUsaLongParaSomaDeProdutos() {
        var vazio = new CatalogoProdutos(CLOCK);
        for (String sku : java.util.List.of("X", "Y")) {
            vazio.cadastrarProduto(sku, "Item", "Teste", CatalogoProdutos.Unidade.CAIXA,
                    1, Integer.MAX_VALUE, BigDecimal.ONE);
        }
        var relatorio = new RelatoriosEstoque(vazio, new EstoqueLocalizado(vazio, CLOCK), CLOCK);
        assertEquals(java.util.List.of(new RelatoriosEstoque.ReposicaoUnidade(
                CatalogoProdutos.Unidade.CAIXA, 2, 4294967294L)), relatorio.reposicaoPorUnidade());
    }
    @Test void resumoReservasHistoricoIncluiLimitesEIgnoraFuturas() {
        var instante = new java.util.concurrent.atomic.AtomicReference<>(CLOCK.instant());
        var relogio = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zona) { return Clock.fixed(instante.get(), zona); }
            public Instant instant() { return instante.get(); }
        };
        var local = new EstoqueLocalizado(catalogo, relogio);
        local.cadastrarLocal("DEP", "Fictício");
        local.receber("A", "DEP", 12, "NF");
        var primeira = local.reservar("A", "DEP", 3, "PED-PRIVADO");
        var segunda = local.reservar("A", "DEP", 2, "PED-PRIVADO");
        instante.set(CLOCK.instant().plusSeconds(1));
        local.atenderReserva(primeira.id());
        instante.set(CLOCK.instant().plusSeconds(2));
        local.cancelarReserva(segunda.id());
        local.reservar("A", "DEP", 1, "PED-PRIVADO");
        var report = new RelatoriosEstoque(catalogo, local, relogio);
        var antes = local.historico(null, null);
        assertEquals(new RelatoriosEstoque.ResumoReservas(0, 0, 0),
                report.resumoReservasEm(CLOCK.instant().minusNanos(1)));
        var passado = report.resumoReservasEm(CLOCK.instant());
        assertEquals(new RelatoriosEstoque.ResumoReservas(2, 0, 0), passado);
        assertEquals(new RelatoriosEstoque.ResumoReservas(1, 1, 0),
                report.resumoReservasEm(CLOCK.instant().plusSeconds(1)));
        assertEquals(new RelatoriosEstoque.ResumoReservas(1, 1, 1),
                report.resumoReservasEm(CLOCK.instant().plusSeconds(2)));
        assertEquals("estado;reservas\nATIVA;1\nATENDIDA;1\nCANCELADA;1\n",
                report.exportarResumoReservasCsv(CLOCK.instant().plusSeconds(2)));
        assertEquals(antes, local.historico(null, null));
        assertEquals(new RelatoriosEstoque.ResumoReservas(2, 0, 0), passado);
    }

    @Test void resumoReservasVazioEReferenciaObrigatoria() {
        assertEquals(new RelatoriosEstoque.ResumoReservas(0, 0, 0),
                relatorios.resumoReservasEm(CLOCK.instant()));
        assertEquals("estado;reservas\nATIVA;0\nATENDIDA;0\nCANCELADA;0\n",
                relatorios.exportarResumoReservasCsv(CLOCK.instant()));
        assertThrows(NullPointerException.class, () -> relatorios.resumoReservasEm(null));
    }

    @Test void resumoReservasFinalizadasNoMesmoInstanteNaoFicamAtivas() {
        estoque.receber("A", "L1", 10, "NF");
        var reserva = estoque.reservar("A", "L1", 3, "PED");
        estoque.cancelarReserva(reserva.id());
        assertEquals(new RelatoriosEstoque.ResumoReservas(0, 0, 1),
                relatorios.resumoReservasEm(CLOCK.instant()));
    }
}
