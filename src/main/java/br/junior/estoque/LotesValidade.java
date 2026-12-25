package br.junior.estoque;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;

public final class LotesValidade {
    public record Lote(String sku, String numero, LocalDate validade,
            int recebido, int saldo, java.time.Instant recebidoEm) {
        public Lote {
            if (recebido <= 0 || saldo < 0 || saldo > recebido)
                throw new IllegalArgumentException("Quantidade do lote inválida");
            Objects.requireNonNull(validade);
            Objects.requireNonNull(recebidoEm);
        }

        public boolean vencido(LocalDate hoje) {
            return validade.isBefore(hoje);
        }

        public boolean venceAte(LocalDate hoje, int dias) {
            return !vencido(hoje) && !validade.isAfter(hoje.plusDays(dias));
        }
    }

    public record ConsumoLote(String sku, String numero, int quantidade,
            java.time.Instant quando, String referencia) {
        public ConsumoLote {
            if (quantidade <= 0) throw new IllegalArgumentException("Quantidade inválida");
            Objects.requireNonNull(quando);
        }
    }

    public record SeparacaoLote(String numero, LocalDate validade, int quantidade) {
        public SeparacaoLote {
            Objects.requireNonNull(numero);
            Objects.requireNonNull(validade);
            if (quantidade <= 0) throw new IllegalArgumentException("Quantidade inválida");
        }
    }

    public static final class PlanoConsumo {
        private final Object origem;
        private final String sku;
        private final int quantidade;
        private final List<SeparacaoLote> separacoes;
        // Acessado apenas sob o lock da instância emissora.
        private boolean confirmado;

        private PlanoConsumo(Object origem, String sku, int quantidade, List<SeparacaoLote> separacoes) {
            this.origem = origem;
            this.sku = sku;
            this.quantidade = quantidade;
            this.separacoes = List.copyOf(separacoes);
        }

        public String sku() { return sku; }
        public int quantidade() { return quantidade; }
        public List<SeparacaoLote> separacoes() { return separacoes; }
    }

    private record Chave(String sku, String numero) { }

    private final CatalogoProdutos catalogo;
    private final Clock clock;
    private final Object origemPlano = new Object();
    private final Map<Chave, Lote> lotes = new HashMap<>();
    private final List<ConsumoLote> consumos = new ArrayList<>();

    public LotesValidade(CatalogoProdutos catalogo, Clock clock) {
        this.catalogo = Objects.requireNonNull(catalogo);
        this.clock = Objects.requireNonNull(clock);
    }

    public LotesValidade(CatalogoProdutos catalogo) {
        this(catalogo, Clock.systemUTC());
    }

    private Chave chave(String sku, String numero) {
        var produto = catalogo.obterProduto(sku);
        var lote = CatalogoProdutos.validarCodigo(numero, "Lote");
        return new Chave(produto.sku(), lote);
    }

    public synchronized Lote receber(String sku, String numero, LocalDate validade,
            int quantidade) {
        var chave = chave(sku, numero);
        if (!catalogo.obterProduto(sku).ativo())
            throw new IllegalStateException("Produto inativo");
        Objects.requireNonNull(validade, "Validade obrigatória");
        if (quantidade <= 0) throw new IllegalArgumentException("Quantidade inválida");
        var momento = clock.instant();
        if (validade.isBefore(LocalDate.ofInstant(momento, ZoneOffset.UTC)))
            throw new IllegalArgumentException("Lote já vencido");
        if (lotes.containsKey(chave))
            throw new IllegalStateException("Lote duplicado");
        var lote = new Lote(chave.sku(), chave.numero(), validade,
                quantidade, quantidade, momento);
        lotes.put(chave, lote);
        return lote;
    }

    public synchronized Lote obter(String sku, String numero) {
        var chave = chave(sku, numero);
        var lote = lotes.get(chave);
        if (lote == null) throw new NoSuchElementException("Lote não encontrado");
        return lote;
    }

    public synchronized List<Lote> listar(String sku, boolean incluirZerados) {
        String filtro = sku == null ? null : catalogo.obterProduto(sku).sku();
        return lotes.values().stream()
                .filter(l -> filtro == null || l.sku().equals(filtro))
                .filter(l -> incluirZerados || l.saldo() > 0)
                .sorted(Comparator.comparing(Lote::validade)
                        .thenComparing(Lote::sku).thenComparing(Lote::numero))
                .toList();
    }

    /** Saldo atual dos lotes recebidos até a data UTC e válidos nela; não reconstrói saldo histórico. */
    public synchronized int disponivel(String sku, LocalDate data) {
        var produto = catalogo.obterProduto(sku);
        Objects.requireNonNull(data);
        return Math.toIntExact(disponivelExato(produto.sku(), data));
    }

    private long disponivelExato(String sku, LocalDate data) {
        return lotes.values().stream()
                .filter(l -> l.sku().equals(sku) && !l.vencido(data))
                .filter(l -> !LocalDate.ofInstant(l.recebidoEm(), ZoneOffset.UTC).isAfter(data))
                .mapToLong(Lote::saldo).sum();
    }

    /** Prevê a separação no estado atual, sem reservar nem baixar saldo. */
    public synchronized List<SeparacaoLote> planejarConsumo(String sku, int quantidade) {
        return preverConsumo(sku, quantidade).separacoes();
    }

    /** Vincula a separação ao SKU e à quantidade para uma possível confirmação. */
    public synchronized PlanoConsumo preverConsumo(String sku, int quantidade) {
        if (quantidade <= 0) throw new IllegalArgumentException("Quantidade inválida");
        var produto = catalogo.obterProduto(sku);
        return new PlanoConsumo(origemPlano, produto.sku(), quantidade, montarSeparacao(produto.sku(), quantidade, clock.instant()));
    }

    private List<SeparacaoLote> montarSeparacao(String sku, int quantidade, Instant momento) {
        var data = LocalDate.ofInstant(momento, ZoneOffset.UTC);
        var candidatos = listar(sku, false);
        int restante = quantidade;
        var plano = new ArrayList<SeparacaoLote>();
        for (var lote : candidatos) {
            if (lote.vencido(data) || lote.recebidoEm().isAfter(momento)) continue;
            int retirado = Math.min(restante, lote.saldo());
            plano.add(new SeparacaoLote(lote.numero(), lote.validade(), retirado));
            restante -= retirado;
            if (restante == 0) return List.copyOf(plano);
        }
        throw new IllegalStateException("Lotes válidos insuficientes");
    }

    public synchronized List<ConsumoLote> consumir(String sku, int quantidade,
            String referencia) {
        if (quantidade <= 0) throw new IllegalArgumentException("Quantidade inválida");
        var produto = catalogo.obterProduto(sku);
        var motivo = CatalogoProdutos.validarTexto(referencia, "Referência", 120);
        var momento = clock.instant();
        var plano = montarSeparacao(produto.sku(), quantidade, momento);
        return registrarConsumo(produto.sku(), plano, momento, motivo);
    }

    /** Baixa uma separação ainda idêntica uma única vez para o plano emitido. */
    public synchronized List<ConsumoLote> confirmarConsumo(PlanoConsumo esperado, String referencia) {
        Objects.requireNonNull(esperado, "Plano obrigatório");
        if (esperado.origem != origemPlano) throw new IllegalArgumentException("Plano de outro estoque");
        if (esperado.confirmado) throw new IllegalStateException("Plano já confirmado");
        var produto = catalogo.obterProduto(esperado.sku());
        var motivo = CatalogoProdutos.validarTexto(referencia, "Referência", 120);
        var momento = clock.instant();
        var plano = montarSeparacao(produto.sku(), esperado.quantidade(), momento);
        if (!plano.equals(esperado.separacoes()))
            throw new IllegalStateException("Separação FEFO mudou; gere uma nova prévia");
        var consumosRegistrados = registrarConsumo(produto.sku(), plano, momento, motivo);
        esperado.confirmado = true;
        return consumosRegistrados;
    }

    private List<ConsumoLote> registrarConsumo(String sku, List<SeparacaoLote> plano,
            Instant instante, String motivo) {
        var feitos = new ArrayList<ConsumoLote>();
        for (var item : plano) {
            var chave = new Chave(sku, item.numero());
            var lote = lotes.get(chave);
            lotes.put(chave, new Lote(lote.sku(), lote.numero(), lote.validade(),
                    lote.recebido(), lote.saldo() - item.quantidade(), lote.recebidoEm()));
            feitos.add(new ConsumoLote(lote.sku(), lote.numero(),
                    item.quantidade(), instante, motivo));
        }
        consumos.addAll(feitos);
        return List.copyOf(feitos);
    }

    public synchronized List<Lote> vencendoEm(int dias) {
        if (dias < 0 || dias > 3650)
            throw new IllegalArgumentException("Intervalo inválido");
        var momento = clock.instant();
        var data = LocalDate.ofInstant(momento, ZoneOffset.UTC);
        return lotes.values().stream()
                .filter(l -> l.saldo() > 0 && !l.recebidoEm().isAfter(momento))
                .filter(l -> l.venceAte(data, dias))
                .sorted(Comparator.comparing(Lote::validade)
                        .thenComparing(Lote::numero))
                .toList();
    }

    public synchronized List<Lote> vencidos() {
        var momento = clock.instant();
        var data = LocalDate.ofInstant(momento, ZoneOffset.UTC);
        return lotes.values().stream()
                .filter(l -> l.saldo() > 0 && !l.recebidoEm().isAfter(momento))
                .filter(l -> l.vencido(data))
                .sorted(Comparator.comparing(Lote::validade)
                        .thenComparing(Lote::numero))
                .toList();
    }

    public synchronized List<ConsumoLote> historico(String sku) {
        String filtro = sku == null ? null : catalogo.obterProduto(sku).sku();
        return consumos.stream()
                .filter(c -> filtro == null || c.sku().equals(filtro))
                .toList();
    }

    public synchronized int saldoTotal(String sku) {
        var produto = catalogo.obterProduto(sku);
        var total = lotes.values().stream().filter(l -> l.sku().equals(produto.sku()))
                .mapToLong(Lote::saldo).sum();
        return Math.toIntExact(total);
    }
}
