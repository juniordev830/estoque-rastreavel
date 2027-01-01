package br.junior.estoque;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class CatalogoProdutosTest {
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-11-08T12:00:00Z"), ZoneOffset.UTC);
    private final CatalogoProdutos catalogo = new CatalogoProdutos(CLOCK);

    private CatalogoProdutos.Produto cadastrar(String sku) {
        return catalogo.cadastrarProduto(sku, "Mouse", "Periféricos",
                CatalogoProdutos.Unidade.UNIDADE, 3, 15, new BigDecimal("25.50"));
    }

    @Test void codigoNormalizadoNaoPodeUltrapassarLimiteNemCriarCadastroInacessivel() {
        var limite = "ß".repeat(25);
        var excede = "ß".repeat(26);
        var produto = cadastrar(limite);
        assertEquals("SS".repeat(25), produto.sku());
        assertEquals(produto, catalogo.obterProduto(produto.sku()));
        var antes = catalogo.listarProdutos(null, null, null);
        var auditoriaAntes = catalogo.auditoria();
        assertThrows(IllegalArgumentException.class, () -> cadastrar(excede));
        assertEquals(antes, catalogo.listarProdutos(null, null, null));
        assertEquals(auditoriaAntes, catalogo.auditoria());
    }

    @Test void limiteDeCodigoNormalizadoValeTambemParaFornecedorLocalELote() {
        var excede = "ß".repeat(26);
        assertThrows(IllegalArgumentException.class,
                () -> catalogo.cadastrarFornecedor(excede, "Fornecedor fictício", "teste@example.invalid"));
        assertTrue(catalogo.listarFornecedores(false).isEmpty());
        cadastrar("A");
        var locais = new EstoqueLocalizado(catalogo, CLOCK);
        assertThrows(IllegalArgumentException.class, () -> locais.cadastrarLocal(excede, "Depósito fictício"));
        assertTrue(locais.listarLocais(false).isEmpty());
        var lotes = new LotesValidade(catalogo, CLOCK);
        assertThrows(IllegalArgumentException.class, () -> lotes.receber("A", excede,
                java.time.LocalDate.ofInstant(CLOCK.instant(), java.time.ZoneOffset.UTC), 5));
        assertTrue(lotes.listar("A", true).isEmpty());
    }

    @Test void cadastroNormalizaSkuENome() {
        var p = catalogo.cadastrarProduto(" ab-01 ", " Mouse ", " Periféricos ",
                CatalogoProdutos.Unidade.UNIDADE, 3, 15, new BigDecimal("25.50"));
        assertEquals("AB-01", p.sku());
        assertEquals("Mouse", p.nome());
        assertEquals("Periféricos", p.categoria());
        assertEquals(CLOCK.instant(), p.criadoEm());
        assertTrue(p.ativo());
    }

    @Test void textoInvalidoNaoRegistraCadastroOuMovimentos() {
        var produto = cadastrar("A");
        var estoque = new EstoqueLocalizado(catalogo, CLOCK);
        estoque.cadastrarLocal("DEP", "Depósito");
        estoque.receber("A", "DEP", 5, "NF fictícia");
        var lotes = new LotesValidade(catalogo, CLOCK);
        lotes.receber("A", "LOTE", java.time.LocalDate.of(2026, 11, 9), 5);
        var auditoria = catalogo.auditoria();
        var eventos = estoque.historico(null, null);
        var invalido = List.of("\tItem", "Item\n", "Item\u007f", "Item\u0085",
                "Item\uD800", "Item\uDC00", "Item\u2028", "Item\u2029");
        for (String valor : invalido) {
            assertThrows(IllegalArgumentException.class, () ->
                    catalogo.atualizarProduto("A", valor, "TI", CatalogoProdutos.Unidade.UNIDADE, 3, 15, BigDecimal.ONE));
            assertThrows(IllegalArgumentException.class, () -> estoque.receber("A", "DEP", 1, valor));
            assertThrows(IllegalArgumentException.class, () -> lotes.consumir("A", 1, valor));
            assertEquals(produto, catalogo.obterProduto("A"));
            assertEquals(auditoria, catalogo.auditoria());
            assertEquals(eventos, estoque.historico(null, null));
            assertEquals(5, estoque.consultar("A", "DEP").quantidadeFisica());
            assertEquals(5, lotes.saldoTotal("A"));
            assertTrue(lotes.historico("A").isEmpty());
        }
        var valido = catalogo.atualizarProduto("A", "  Peça ☀️ 🚲  ", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 3, 15, BigDecimal.ONE);
        assertEquals("Peça ☀️ 🚲", valido.nome());
    }

    @Test void rejeitaSkuInvalido() {
        assertThrows(IllegalArgumentException.class, () -> cadastrar(""));
        assertThrows(IllegalArgumentException.class, () -> cadastrar("a b"));
        assertThrows(IllegalArgumentException.class, () -> cadastrar("á"));
        assertThrows(IllegalArgumentException.class, () -> cadastrar("a/b"));
    }

    @Test void rejeitaDuplicidadeCaseInsensitive() {
        cadastrar("ab-01");
        assertThrows(IllegalStateException.class, () -> cadastrar("AB-01"));
        assertEquals(1, catalogo.listarProdutos(null, null, null).size());
    }

    @Test void validaFaixasDeEstoque() {
        assertThrows(IllegalArgumentException.class, () ->
                catalogo.cadastrarProduto("A", "Mouse", "TI",
                        CatalogoProdutos.Unidade.UNIDADE, -1, 10, BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () ->
                catalogo.cadastrarProduto("A", "Mouse", "TI",
                        CatalogoProdutos.Unidade.UNIDADE, 10, 5, BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () ->
                catalogo.cadastrarProduto("A", "Mouse", "TI",
                        CatalogoProdutos.Unidade.UNIDADE, 0, 0, BigDecimal.ZERO));
    }

    @Test void validaCustoMonetario() {
        assertThrows(IllegalArgumentException.class, () ->
                catalogo.cadastrarProduto("A", "Mouse", "TI",
                        CatalogoProdutos.Unidade.UNIDADE, 0, 10, new BigDecimal("-1")));
        assertThrows(IllegalArgumentException.class, () ->
                catalogo.cadastrarProduto("A", "Mouse", "TI",
                        CatalogoProdutos.Unidade.UNIDADE, 0, 10, new BigDecimal("1.234")));
        assertEquals(new BigDecimal("1.00"),
                catalogo.cadastrarProduto("A", "Mouse", "TI",
                        CatalogoProdutos.Unidade.UNIDADE, 0, 10,
                        BigDecimal.ONE).custoUnitario());
    }

    @Test void calculaReposicao() {
        var p = cadastrar("A");
        assertTrue(p.precisaRepor(2));
        assertFalse(p.precisaRepor(3));
        assertEquals(13, p.quantidadeSugerida(2));
        assertEquals(0, p.quantidadeSugerida(3));
    }

    @Test void atualizaSemPerderCriacao() {
        var antes = cadastrar("A");
        var depois = catalogo.atualizarProduto("a", "Teclado", "TI",
                CatalogoProdutos.Unidade.CAIXA, 5, 20, new BigDecimal("100.00"));
        assertEquals(antes.criadoEm(), depois.criadoEm());
        assertEquals("Teclado", depois.nome());
        assertEquals(5, depois.estoqueMinimo());
        assertEquals(CatalogoProdutos.Unidade.CAIXA, depois.unidade());
    }

    @Test void desativaEReativa() {
        cadastrar("A");
        assertFalse(catalogo.alterarAtivo("A", false).ativo());
        assertTrue(catalogo.listarProdutos(null, null, true).isEmpty());
        assertTrue(catalogo.alterarAtivo("A", true).ativo());
    }

    @Test void filtraProdutosPorNomeCategoriaEAtividade() {
        cadastrar("A");
        catalogo.cadastrarProduto("B", "Monitor", "Vídeo",
                CatalogoProdutos.Unidade.UNIDADE, 1, 10, BigDecimal.TEN);
        assertEquals(1, catalogo.listarProdutos("MOU", null, null).size());
        assertEquals(1, catalogo.listarProdutos(null, "vídeo", null).size());
        catalogo.alterarAtivo("B", false);
        assertEquals(1, catalogo.listarProdutos(null, null, true).size());
    }

    @Test void filtrosMalformadosNaoAmpliamConsultaNemAlteramCatalogo() {
        var primeiro = cadastrar("A");
        var segundo = catalogo.cadastrarProduto("B", "Peça 🚲", "Vídeo",
                CatalogoProdutos.Unidade.UNIDADE, 1, 10, BigDecimal.TEN);
        var produtos = catalogo.listarProdutos(null, null, null);
        var auditoria = catalogo.auditoria();

        // In particular, trim() silently removed a control-only filter and
        // made the lookup equivalent to omitting the filter entirely.
        var invalidos = List.of("\u0000", "\t", "\r\n", " \u001b ", "\u007f",
                "\u0085", "Item\u2028", "Item\u2029", "Item\u202e",
                "Item\u2066", "Item\uD800", "Item\uDC00", "\tMouse");
        for (var invalido : invalidos) {
            assertThrows(IllegalArgumentException.class,
                    () -> catalogo.listarProdutos(invalido, null, null));
            assertThrows(IllegalArgumentException.class,
                    () -> catalogo.listarProdutos(null, invalido, null));
        }
        assertEquals(produtos, catalogo.listarProdutos("", "   ", null));
        assertEquals(List.of(primeiro), catalogo.listarProdutos(" mou ", "periféricos", null));
        assertEquals(List.of(segundo), catalogo.listarProdutos("🚲", " VÍDEO ", true));
        assertEquals(produtos, catalogo.listarProdutos(null, null, null));
        assertEquals(auditoria, catalogo.auditoria());
    }

    @Test void retornaProdutosOrdenadosPorSku() {
        cadastrar("Z");
        cadastrar("B");
        cadastrar("A");
        assertEquals(java.util.List.of("A", "B", "Z"),
                catalogo.listarProdutos(null, null, null).stream()
                        .map(CatalogoProdutos.Produto::sku).toList());
    }

    @Test void produtoInexistenteGeraErro() {
        assertThrows(java.util.NoSuchElementException.class,
                () -> catalogo.obterProduto("NAO"));
        assertThrows(java.util.NoSuchElementException.class,
                () -> catalogo.atualizarProduto("NAO", "X", "Y",
                        CatalogoProdutos.Unidade.UNIDADE, 0, 1, BigDecimal.ONE));
    }

    @Test void cadastraFornecedorNormalizado() {
        var f = catalogo.cadastrarFornecedor("for-01", "Fornecedor", " VENDAS@EXEMPLO.COM ");
        assertEquals("FOR-01", f.codigo());
        assertEquals("vendas@exemplo.com", f.email());
        assertTrue(f.ativo());
    }

    @Test void fornecedorRejeitaEmailInvalido() {
        assertThrows(IllegalArgumentException.class,
                () -> catalogo.cadastrarFornecedor("F", "Fornecedor", "invalido"));
        assertThrows(IllegalArgumentException.class,
                () -> catalogo.cadastrarFornecedor("F", "Fornecedor", "a@dominio"));
    }

    @Test void fornecedorDuplicadoNaoSobrescreve() {
        catalogo.cadastrarFornecedor("F", "Primeiro", "a@exemplo.com");
        assertThrows(IllegalStateException.class,
                () -> catalogo.cadastrarFornecedor("f", "Segundo", "b@exemplo.com"));
        assertEquals("Primeiro", catalogo.obterFornecedor("F").nome());
    }

    @Test void vinculaEDesvinculaFornecedor() {
        cadastrar("A");
        catalogo.cadastrarFornecedor("F", "Fornecedor", "a@exemplo.com");
        catalogo.vincularFornecedor("A", "F");
        assertEquals(1, catalogo.fornecedoresDe("A").size());
        assertThrows(IllegalStateException.class, () -> catalogo.vincularFornecedor("A", "F"));
        catalogo.desvincularFornecedor("A", "F");
        assertTrue(catalogo.fornecedoresDe("A").isEmpty());
    }

    @Test void naoVinculaInativos() {
        cadastrar("A");
        catalogo.cadastrarFornecedor("F", "Fornecedor", "a@exemplo.com");
        catalogo.atualizarFornecedor("F", "Fornecedor", "a@exemplo.com", false);
        assertThrows(IllegalStateException.class, () -> catalogo.vincularFornecedor("A", "F"));
        catalogo.atualizarFornecedor("F", "Fornecedor", "a@exemplo.com", true);
        catalogo.alterarAtivo("A", false);
        assertThrows(IllegalStateException.class, () -> catalogo.vincularFornecedor("A", "F"));
    }

    @Test void atualizaFornecedorEFiltraAtivos() {
        catalogo.cadastrarFornecedor("F", "Fornecedor", "a@exemplo.com");
        var novo = catalogo.atualizarFornecedor("F", "Novo", "b@exemplo.com", false);
        assertEquals("Novo", novo.nome());
        assertEquals("b@exemplo.com", novo.email());
        assertEquals(0, catalogo.listarFornecedores(true).size());
        assertEquals(1, catalogo.listarFornecedores(false).size());
    }

    @Test void auditoriaPreservaEventos() {
        cadastrar("A");
        catalogo.alterarAtivo("A", false);
        var eventos = catalogo.auditoria();
        assertEquals(2, eventos.size());
        assertEquals("Criado", eventos.get(0).acao());
        assertEquals("Desativado", eventos.get(1).acao());
        assertThrows(UnsupportedOperationException.class, eventos::clear);
    }
    private static final class RelogioDeTeste extends Clock {
        int leituras;
        int falharNaLeitura = Integer.MAX_VALUE;

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zona) {
            return Clock.fixed(instant(), zona);
        }

        @Override public Instant instant() {
            int leitura = ++leituras;
            if (leitura >= falharNaLeitura) throw new IllegalStateException("Relógio indisponível");
            return CLOCK.instant().plusSeconds(leitura);
        }
    }

    private static CatalogoProdutos.Produto cadastrar(CatalogoProdutos destino, String sku) {
        return destino.cadastrarProduto(sku, "Mouse", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 3, 15, new BigDecimal("25.50"));
    }

    @Test void cadastroDeProdutoUsaMesmoInstanteNaAuditoria() {
        var clock = new RelogioDeTeste();
        var destino = new CatalogoProdutos(clock);
        clock.falharNaLeitura = 2;
        var produto = cadastrar(destino, "A");
        assertEquals(1, clock.leituras);
        assertEquals(produto.criadoEm(), destino.auditoria().get(0).quando());
    }

    @Test void falhaDoRelogioNaoAlteraProdutosFornecedoresOuAuditoria() {
        var clock = new RelogioDeTeste();
        var destino = new CatalogoProdutos(clock);
        var produto = cadastrar(destino, "A");
        var fornecedor = destino.cadastrarFornecedor("F", "Fornecedor", "a@exemplo.com");
        var antes = destino.auditoria();
        clock.falharNaLeitura = clock.leituras + 1;

        assertThrows(IllegalStateException.class, () -> cadastrar(destino, "B"));
        assertThrows(IllegalStateException.class, () ->
                destino.atualizarProduto("A", "Novo", "TI", CatalogoProdutos.Unidade.CAIXA,
                        1, 10, BigDecimal.TEN));
        assertThrows(IllegalStateException.class, () -> destino.alterarAtivo("A", false));
        assertThrows(IllegalStateException.class, () ->
                destino.cadastrarFornecedor("G", "Outro", "g@exemplo.com"));
        assertThrows(IllegalStateException.class, () ->
                destino.atualizarFornecedor("F", "Novo", "b@exemplo.com", false));

        assertAll(
                () -> assertEquals(List.of(produto), destino.listarProdutos(null, null, null)),
                () -> assertEquals(List.of(fornecedor), destino.listarFornecedores(false)),
                () -> assertEquals(antes, destino.auditoria()));
        clock.falharNaLeitura = Integer.MAX_VALUE;
        cadastrar(destino, "B");
        assertEquals(antes.size() + 1, destino.auditoria().size());
    }

    @Test void falhaDoRelogioNaoAlteraVinculosNemAuditoria() {
        var clock = new RelogioDeTeste();
        var destino = new CatalogoProdutos(clock);
        cadastrar(destino, "A");
        var fornecedor = destino.cadastrarFornecedor("F", "Fornecedor", "f@exemplo.com");
        destino.cadastrarFornecedor("G", "Outro", "g@exemplo.com");
        destino.vincularFornecedor("A", "F");
        var antes = destino.auditoria();
        clock.falharNaLeitura = clock.leituras + 1;

        assertThrows(IllegalStateException.class, () -> destino.vincularFornecedor("A", "G"));
        assertThrows(IllegalStateException.class, () -> destino.desvincularFornecedor("A", "F"));
        assertAll(
                () -> assertEquals(List.of(fornecedor), destino.fornecedoresDe("A")),
                () -> assertEquals(antes, destino.auditoria()));

        clock.falharNaLeitura = Integer.MAX_VALUE;
        destino.desvincularFornecedor("A", "F");
        destino.vincularFornecedor("A", "G");
        assertEquals(List.of("G"), destino.fornecedoresDe("A").stream()
                .map(CatalogoProdutos.Fornecedor::codigo).toList());
        assertEquals(antes.size() + 2, destino.auditoria().size());
    }
}
