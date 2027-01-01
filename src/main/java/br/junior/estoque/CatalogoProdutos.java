package br.junior.estoque;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class CatalogoProdutos {
    public enum Unidade { UNIDADE, CAIXA, QUILOGRAMA, LITRO }

    public record Produto(
            String sku,
            String nome,
            String categoria,
            Unidade unidade,
            int estoqueMinimo,
            int estoqueMaximo,
            BigDecimal custoUnitario,
            boolean ativo,
            Instant criadoEm) {
        public Produto {
            sku = validarCodigo(sku, "SKU");
            nome = validarTexto(nome, "Nome", 160);
            categoria = validarTexto(categoria, "Categoria", 100);
            Objects.requireNonNull(unidade, "Unidade obrigatória");
            if (estoqueMinimo < 0) throw new IllegalArgumentException("Mínimo negativo");
            if (estoqueMaximo <= 0 || estoqueMaximo < estoqueMinimo)
                throw new IllegalArgumentException("Máximo inválido");
            custoUnitario = validarCusto(custoUnitario);
            Objects.requireNonNull(criadoEm, "Criação obrigatória");
        }

        public boolean precisaRepor(int saldoDisponivel) {
            return ativo && saldoDisponivel < estoqueMinimo;
        }

        public int quantidadeSugerida(int saldoDisponivel) {
            if (!precisaRepor(saldoDisponivel)) return 0;
            return Math.max(0, estoqueMaximo - saldoDisponivel);
        }
    }

    public record Fornecedor(
            String codigo,
            String nome,
            String email,
            boolean ativo) {
        public Fornecedor {
            codigo = validarCodigo(codigo, "Código");
            nome = validarTexto(nome, "Nome", 160);
            email = validarEmail(email);
        }
    }

    public record AlteracaoCatalogo(
            Instant quando,
            String entidade,
            String codigo,
            String acao) {
        public AlteracaoCatalogo {
            Objects.requireNonNull(quando);
            Objects.requireNonNull(entidade);
            Objects.requireNonNull(codigo);
            Objects.requireNonNull(acao);
        }
    }

    private final Clock clock;
    private final Map<String, Produto> produtos = new HashMap<>();
    private final Map<String, Fornecedor> fornecedores = new HashMap<>();
    private final Map<String, Set<String>> fornecimento = new HashMap<>();
    private final List<AlteracaoCatalogo> auditoria = new ArrayList<>();

    public CatalogoProdutos() {
        this(Clock.systemUTC());
    }

    public CatalogoProdutos(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "Relógio obrigatório");
    }

    static String validarCodigo(String valor, String campo) {
        var texto = validarTexto(valor, campo, 50).toUpperCase(java.util.Locale.ROOT);
        // Uppercasing may expand a Unicode character into several ASCII letters.
        // Validate the canonical code too, so it remains valid for later lookup.
        if (texto.length() > 50)
            throw new IllegalArgumentException(campo + " excede o limite");
        if (!texto.matches("[A-Z0-9][A-Z0-9._-]*"))
            throw new IllegalArgumentException(campo + " contém caracteres inválidos");
        return texto;
    }

    static String validarTexto(String valor, String campo, int limite) {
        if (valor == null || valor.isBlank())
            throw new IllegalArgumentException(campo + " obrigatório");
        validarCaracteresTexto(valor, campo);
        var texto = valor.trim();
        if (texto.length() > limite)
            throw new IllegalArgumentException(campo + " excede o limite");
        return texto;
    }

    private static void validarCaracteresTexto(String valor, String campo) {
        // Validate raw input before trim can hide controls at field boundaries.
        // codePoints preserves valid supplementary pairs and exposes isolated surrogates.
        if (valor.codePoints().anyMatch(c -> Character.isISOControl(c)
                || (c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE)
                || c == 0x2028 || c == 0x2029
                // Explicit direction controls can visually reorder report cells.
                || c == 0x061C || c == 0x200E || c == 0x200F
                || (c >= 0x202A && c <= 0x202E)
                || (c >= 0x2066 && c <= 0x2069)))
            throw new IllegalArgumentException(campo + " contém caracteres inválidos");
    }

    // Null, empty and plain spaces retain their original no-filter semantics;
    // malformed input must not turn into an unfiltered query after trimming.
    private static String validarFiltro(String valor, String campo) {
        if (valor == null) return "";
        validarCaracteresTexto(valor, campo);
        return valor.trim();
    }

    static BigDecimal validarCusto(BigDecimal custo) {
        Objects.requireNonNull(custo, "Custo obrigatório");
        if (custo.signum() < 0 || custo.compareTo(new BigDecimal("1000000")) > 0)
            throw new IllegalArgumentException("Custo fora do intervalo");
        if (custo.scale() > 2)
            throw new IllegalArgumentException("Custo deve ter no máximo duas casas");
        return custo.setScale(2, RoundingMode.UNNECESSARY);
    }

    static String validarEmail(String email) {
        var texto = validarTexto(email, "Email", 254).toLowerCase(java.util.Locale.ROOT);
        int arroba = texto.indexOf('@');
        if (arroba <= 0 || arroba == texto.length() - 1 || texto.contains(" ")
                || !texto.substring(arroba + 1).contains("."))
            throw new IllegalArgumentException("Email inválido");
        return texto;
    }

    // Prepare the event before mutating the catalog: a failing Clock must not
    // leave a change that was reported as unsuccessful and is missing from the audit.
    private AlteracaoCatalogo prepararAuditoria(String entidade, String codigo, String acao) {
        return new AlteracaoCatalogo(clock.instant(), entidade, codigo, acao);
    }

    public synchronized Produto cadastrarProduto(String sku, String nome, String categoria,
            Unidade unidade, int minimo, int maximo, BigDecimal custo) {
        var produto = new Produto(sku, nome, categoria, unidade, minimo, maximo,
                custo, true, clock.instant());
        if (produtos.containsKey(produto.sku()))
            throw new IllegalStateException("SKU já cadastrado");
        var evento = new AlteracaoCatalogo(produto.criadoEm(), "Produto", produto.sku(), "Criado");
        produtos.put(produto.sku(), produto);
        auditoria.add(evento);
        return produto;
    }

    public synchronized Produto atualizarProduto(String sku, String nome, String categoria,
            Unidade unidade, int minimo, int maximo, BigDecimal custo) {
        var anterior = obterProduto(sku);
        var atualizado = new Produto(anterior.sku(), nome, categoria, unidade,
                minimo, maximo, custo, anterior.ativo(), anterior.criadoEm());
        var evento = prepararAuditoria("Produto", atualizado.sku(), "Atualizado");
        produtos.put(atualizado.sku(), atualizado);
        auditoria.add(evento);
        return atualizado;
    }

    public synchronized Produto alterarAtivo(String sku, boolean ativo) {
        var anterior = obterProduto(sku);
        var atualizado = new Produto(anterior.sku(), anterior.nome(),
                anterior.categoria(), anterior.unidade(), anterior.estoqueMinimo(),
                anterior.estoqueMaximo(), anterior.custoUnitario(), ativo,
                anterior.criadoEm());
        var evento = prepararAuditoria("Produto", atualizado.sku(), ativo ? "Ativado" : "Desativado");
        produtos.put(atualizado.sku(), atualizado);
        auditoria.add(evento);
        return atualizado;
    }

    public synchronized Produto obterProduto(String sku) {
        var codigo = validarCodigo(sku, "SKU");
        var produto = produtos.get(codigo);
        if (produto == null) throw new java.util.NoSuchElementException("Produto inexistente: " + codigo);
        return produto;
    }

    public synchronized List<Produto> listarProdutos(String termo, String categoria,
            Boolean ativo) {
        var busca = validarFiltro(termo, "Termo");
        var grupo = validarFiltro(categoria, "Categoria");
        return produtos.values().stream()
                .filter(p -> busca.isEmpty() || p.sku().contains(busca.toUpperCase(java.util.Locale.ROOT))
                        || p.nome().toLowerCase(java.util.Locale.ROOT)
                                .contains(busca.toLowerCase(java.util.Locale.ROOT)))
                .filter(p -> grupo.isEmpty() || p.categoria().equalsIgnoreCase(grupo))
                .filter(p -> ativo == null || p.ativo() == ativo)
                .sorted(Comparator.comparing(Produto::sku))
                .toList();
    }

    public synchronized Fornecedor cadastrarFornecedor(String codigo, String nome, String email) {
        var fornecedor = new Fornecedor(codigo, nome, email, true);
        if (fornecedores.containsKey(fornecedor.codigo()))
            throw new IllegalStateException("Fornecedor já cadastrado");
        var evento = prepararAuditoria("Fornecedor", fornecedor.codigo(), "Criado");
        fornecedores.put(fornecedor.codigo(), fornecedor);
        auditoria.add(evento);
        return fornecedor;
    }

    public synchronized Fornecedor atualizarFornecedor(String codigo, String nome,
            String email, boolean ativo) {
        var anterior = obterFornecedor(codigo);
        var atualizado = new Fornecedor(anterior.codigo(), nome, email, ativo);
        var evento = prepararAuditoria("Fornecedor", atualizado.codigo(), "Atualizado");
        fornecedores.put(atualizado.codigo(), atualizado);
        auditoria.add(evento);
        return atualizado;
    }

    public synchronized Fornecedor obterFornecedor(String codigo) {
        var chave = validarCodigo(codigo, "Fornecedor");
        var fornecedor = fornecedores.get(chave);
        if (fornecedor == null)
            throw new java.util.NoSuchElementException("Fornecedor inexistente: " + chave);
        return fornecedor;
    }

    public synchronized void vincularFornecedor(String sku, String codigoFornecedor) {
        var produto = obterProduto(sku);
        var fornecedor = obterFornecedor(codigoFornecedor);
        if (!produto.ativo() || !fornecedor.ativo())
            throw new IllegalStateException("Produto e fornecedor devem estar ativos");
        var vinculos = fornecimento.get(produto.sku());
        if (vinculos != null && vinculos.contains(fornecedor.codigo()))
            throw new IllegalStateException("Fornecedor já vinculado");
        var evento = prepararAuditoria("Fornecimento", produto.sku(), "Vinculado:" + fornecedor.codigo());
        fornecimento.computeIfAbsent(produto.sku(), k -> new HashSet<>()).add(fornecedor.codigo());
        auditoria.add(evento);
    }

    public synchronized void desvincularFornecedor(String sku, String codigoFornecedor) {
        var produto = obterProduto(sku);
        var fornecedor = obterFornecedor(codigoFornecedor);
        var vinculos = fornecimento.get(produto.sku());
        if (vinculos == null || !vinculos.contains(fornecedor.codigo()))
            throw new java.util.NoSuchElementException("Vínculo não encontrado");
        var evento = prepararAuditoria("Fornecimento", produto.sku(), "Desvinculado:" + fornecedor.codigo());
        vinculos.remove(fornecedor.codigo());
        auditoria.add(evento);
    }

    public synchronized List<Fornecedor> fornecedoresDe(String sku) {
        var produto = obterProduto(sku);
        return fornecimento.getOrDefault(produto.sku(), Set.of()).stream()
                .map(fornecedores::get)
                .sorted(Comparator.comparing(Fornecedor::codigo))
                .toList();
    }

    public synchronized List<AlteracaoCatalogo> auditoria() {
        return List.copyOf(auditoria);
    }

    public synchronized List<Fornecedor> listarFornecedores(boolean somenteAtivos) {
        return fornecedores.values().stream()
                .filter(f -> !somenteAtivos || f.ativo())
                .sorted(Comparator.comparing(Fornecedor::codigo))
                .toList();
    }
}
