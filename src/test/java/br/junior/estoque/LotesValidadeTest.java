package br.junior.estoque;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LotesValidadeTest {
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-11-08T12:00:00Z"), ZoneOffset.UTC);
    private static final LocalDate HOJE = LocalDate.of(2026, 11, 8);
    private CatalogoProdutos catalogo;
    private LotesValidade lotes;

    @BeforeEach void preparar() {
        catalogo = new CatalogoProdutos(CLOCK);
        catalogo.cadastrarProduto("A", "Leite", "Alimentos",
                CatalogoProdutos.Unidade.UNIDADE, 2, 10, new BigDecimal("4.50"));
        lotes = new LotesValidade(catalogo, CLOCK);
    }

    @Test void disponibilidadePorDataNaoContaLoteAntesDoRecebimentoUtc() {
        lotes.receber("A", "L1", HOJE.plusDays(2), 4);
        assertEquals(0, lotes.disponivel("A", HOJE.minusDays(1)));
        assertEquals(4, lotes.disponivel("A", HOJE));
        lotes.consumir("A", 1, "SAÍDA FICTÍCIA");
        assertEquals(3, lotes.disponivel("A", HOJE));
        assertEquals(3, lotes.disponivel("A", HOJE.plusDays(2)));
        assertEquals(0, lotes.disponivel("A", HOJE.plusDays(3)));
    }

    @Test void cadastraLoteNormalizado() {
        var l = lotes.receber("a", " lote-1 ", HOJE.plusDays(5), 10);
        assertEquals("A", l.sku());
        assertEquals("LOTE-1", l.numero());
        assertEquals(10, l.saldo());
        assertEquals(CLOCK.instant(), l.recebidoEm());
    }

    @Test void rejeitaLoteDuplicado() {
        lotes.receber("A", "L1", HOJE.plusDays(5), 10);
        assertThrows(IllegalStateException.class,
                () -> lotes.receber("a", "l1", HOJE.plusDays(5), 1));
        assertEquals(10, lotes.saldoTotal("A"));
    }

    @Test void rejeitaLoteJaVencido() {
        assertThrows(IllegalArgumentException.class,
                () -> lotes.receber("A", "L1", HOJE.minusDays(1), 10));
        assertTrue(lotes.listar(null, true).isEmpty());
    }

    @Test void aceitaLoteComValidadeHoje() {
        lotes.receber("A", "L1", HOJE, 3);
        assertEquals(3, lotes.disponivel("A", HOJE));
        assertEquals(0, lotes.disponivel("A", HOJE.plusDays(1)));
    }

    @Test void recebimentoUsaMesmoInstanteParaValidadeERegistroAoCruzarMeiaNoite() {
        var antesDaMeiaNoite = Instant.parse("2026-11-08T23:59:59Z");
        var instante = new AtomicReference<>(antesDaMeiaNoite);
        var relogio = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zona) { return Clock.fixed(instante.get(), zona); }
            @Override public Instant instant() {
                return instante.getAndUpdate(atual -> atual.plusSeconds(1));
            }
        };
        var estoque = new LotesValidade(catalogo, relogio);

        var lote = estoque.receber("A", "L1", HOJE, 3);
        assertEquals(antesDaMeiaNoite, lote.recebidoEm());
        assertThrows(IllegalArgumentException.class, () -> estoque.receber("A", "L2", HOJE, 2));
        assertEquals(List.of(lote), estoque.listar("A", true));
        assertEquals(3, estoque.saldoTotal("A"));
    }

    @Test void validaQuantidade() {
        assertThrows(IllegalArgumentException.class,
                () -> lotes.receber("A", "L1", HOJE.plusDays(1), 0));
        assertThrows(IllegalArgumentException.class,
                () -> lotes.receber("A", "L1", HOJE.plusDays(1), -1));
        assertThrows(IllegalArgumentException.class,
                () -> lotes.consumir("A", 0, "PED"));
    }

    @Test void naoRecebeProdutoInativo() {
        catalogo.alterarAtivo("A", false);
        assertThrows(IllegalStateException.class,
                () -> lotes.receber("A", "L1", HOJE.plusDays(1), 2));
    }

    @Test void consomePorValidadeMaisProxima() {
        lotes.receber("A", "L2", HOJE.plusDays(10), 10);
        lotes.receber("A", "L1", HOJE.plusDays(2), 4);
        var movimentos = lotes.consumir("A", 6, "PED");
        assertEquals(2, movimentos.size());
        assertEquals("L1", movimentos.get(0).numero());
        assertEquals(4, movimentos.get(0).quantidade());
        assertEquals("L2", movimentos.get(1).numero());
        assertEquals(2, movimentos.get(1).quantidade());
        assertEquals(8, lotes.saldoTotal("A"));
    }

    @Test void retiradaUsaMesmoInstanteParaValidadeEHistoricoAoCruzarMeiaNoite() {
        var antesDaMeiaNoite = Instant.parse("2026-11-08T23:59:59Z");
        var instante = new AtomicReference<>(CLOCK.instant());
        var relogio = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zona) { return Clock.fixed(instant(), zona); }
            @Override public Instant instant() {
                return instante.getAndUpdate(atual -> atual.plusSeconds(1));
            }
        };
        var estoque = new LotesValidade(catalogo, relogio);
        estoque.receber("A", "L1", HOJE, 3);
        estoque.receber("A", "L2", HOJE.plusDays(1), 5);
        instante.set(antesDaMeiaNoite);

        var retiradas = estoque.consumir("A", 4, "PED-FICTICIO");

        assertEquals(List.of(
                new LotesValidade.ConsumoLote("A", "L1", 3, antesDaMeiaNoite, "PED-FICTICIO"),
                new LotesValidade.ConsumoLote("A", "L2", 1, antesDaMeiaNoite, "PED-FICTICIO")),
                retiradas);
        assertEquals(retiradas, estoque.historico("A"));
        assertEquals(4, estoque.saldoTotal("A"));
    }

    @Test void relogioRecuadoNaoConsomeLoteAntesDoRecebimento() {
        var instante = new AtomicReference<>(CLOCK.instant());
        var relogio = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zona) { return Clock.fixed(instante.get(), zona); }
            @Override public Instant instant() { return instante.get(); }
        };
        var estoque = new LotesValidade(catalogo, relogio);
        estoque.receber("A", "ANTERIOR", HOJE.plusDays(1), 1);
        var instanteNovo = CLOCK.instant().plusSeconds(2);
        instante.set(instanteNovo);
        estoque.receber("A", "NOVO", HOJE, 3);
        var prevista = estoque.preverConsumo("A", 2);

        instante.set(instanteNovo.minusNanos(1));
        var saldoAnterior = estoque.listar("A", true);
        assertThrows(IllegalStateException.class, () -> estoque.preverConsumo("A", 2));
        assertThrows(IllegalStateException.class, () -> estoque.consumir("A", 2, "PED-FICTICIO"));
        assertThrows(IllegalStateException.class, () -> estoque.confirmarConsumo(prevista, "PED-FICTICIO"));
        assertEquals(saldoAnterior, estoque.listar("A", true));
        assertTrue(estoque.historico("A").isEmpty());
        assertEquals(List.of(new LotesValidade.SeparacaoLote("ANTERIOR", HOJE.plusDays(1), 1)),
                estoque.planejarConsumo("A", 1));
        assertEquals("ANTERIOR", estoque.consumir("A", 1, "ANTERIOR").get(0).numero());

        instante.set(instanteNovo);
        var retirada = estoque.confirmarConsumo(prevista, "PED-FICTICIO").get(0);
        assertEquals("NOVO", retirada.numero());
        assertEquals(instanteNovo, retirada.quando());
        assertEquals(1, estoque.saldoTotal("A"));
    }

    @Test void planejaSeparacaoFefoSemAlterarSaldoOuHistorico() {
        lotes.receber("A", "L2", HOJE, 4);
        lotes.receber("A", "L1", HOJE, 3);
        lotes.receber("A", "L3", HOJE.plusDays(1), 8);
        lotes.receber("A", "L0", HOJE, 1);
        lotes.consumir("A", 1, "PREPARACAO");
        var historico = lotes.historico("A");

        var plano = lotes.planejarConsumo("a", 5);
        assertEquals(List.of(
                new LotesValidade.SeparacaoLote("L1", HOJE, 3),
                new LotesValidade.SeparacaoLote("L2", HOJE, 2)), plano);
        assertEquals(historico, lotes.historico("A"));
        assertEquals(15, lotes.saldoTotal("A"));
        assertThrows(UnsupportedOperationException.class, plano::clear);

        var consumos = lotes.consumir("A", 5, "PED");
        assertEquals(plano.stream().map(LotesValidade.SeparacaoLote::numero).toList(),
                consumos.stream().map(LotesValidade.ConsumoLote::numero).toList());
        assertEquals(plano.stream().map(LotesValidade.SeparacaoLote::quantidade).toList(),
                consumos.stream().map(LotesValidade.ConsumoLote::quantidade).toList());
        assertEquals(3, plano.get(0).quantidade());
    }

    @Test void confirmaExatamentePlanoImutavelQuandoSeparacaoNaoMuda() {
        lotes.receber("A", "L1", HOJE, 3);
        lotes.receber("A", "L2", HOJE.plusDays(2), 5);
        var plano = lotes.preverConsumo("a", 4);
        assertEquals("A", plano.sku());
        assertEquals(4, plano.quantidade());
        assertThrows(UnsupportedOperationException.class, plano.separacoes()::clear);
        assertEquals(8, lotes.saldoTotal("A"));
        assertTrue(lotes.historico("A").isEmpty());

        // Novo saldo fora da separação não invalida a prévia.
        lotes.receber("A", "L3", HOJE.plusDays(3), 20);
        var consumos = lotes.confirmarConsumo(plano, "PED-FICTICIO");
        assertEquals(List.of("L1", "L2"), consumos.stream().map(LotesValidade.ConsumoLote::numero).toList());
        assertEquals(List.of(3, 1), consumos.stream().map(LotesValidade.ConsumoLote::quantidade).toList());
        assertEquals(consumos, lotes.historico("A"));
        assertEquals(24, lotes.saldoTotal("A"));
    }

    @Test void rejeitaPlanoQuandoChegaLoteDeValidadeMaisProximaSemMudarEstado() {
        lotes.receber("A", "L2", HOJE.plusDays(2), 5);
        var plano = lotes.preverConsumo("A", 4);
        lotes.receber("A", "L1", HOJE, 5);
        var saldos = lotes.listar("A", true);
        assertThrows(IllegalStateException.class, () -> lotes.confirmarConsumo(plano, "PED-FICTICIO"));
        assertEquals(saldos, lotes.listar("A", true));
        assertTrue(lotes.historico("A").isEmpty());

        var corrigido = lotes.preverConsumo("A", 4);
        assertEquals("L1", lotes.confirmarConsumo(corrigido, "PED-FICTICIO").get(0).numero());
        assertEquals(1, lotes.obter("A", "L1").saldo());
        assertEquals(5, lotes.obter("A", "L2").saldo());
        assertEquals(1, lotes.historico("A").size());
    }

    @Test void rejeitaConfirmacaoInsuficienteDepoisDeOutraRetirada() {
        lotes.receber("A", "L1", HOJE, 5);
        var plano = lotes.preverConsumo("A", 4);
        lotes.consumir("A", 2, "OUTRA-RETIRADA");
        var historico = lotes.historico("A");
        assertThrows(IllegalStateException.class, () -> lotes.confirmarConsumo(plano, "PED-FICTICIO"));
        assertEquals(3, lotes.saldoTotal("A"));
        assertEquals(historico, lotes.historico("A"));
    }

    @Test void confirmaCadaPlanoUmaVezMesmoComSaldoSuficiente() {
        lotes.receber("A", "L1", HOJE, 10);
        var plano = lotes.preverConsumo("A", 2);
        var consumos = lotes.confirmarConsumo(plano, "PED-FICTICIO");
        assertThrows(IllegalStateException.class, () -> lotes.confirmarConsumo(plano, "REPETICAO"));
        assertEquals(8, lotes.saldoTotal("A"));
        assertEquals(consumos, lotes.historico("A"));
        assertEquals(1, lotes.confirmarConsumo(lotes.preverConsumo("A", 2), "NOVO-PEDIDO").size());
        assertEquals(6, lotes.saldoTotal("A"));
    }

    @Test void planoIdenticoDeOutraInstanciaNaoPodeSerConfirmado() {
        lotes.receber("A", "L1", HOJE, 10);
        var outroEstoque = new LotesValidade(catalogo, CLOCK);
        outroEstoque.receber("A", "L1", HOJE, 10);
        var plano = lotes.preverConsumo("A", 2);
        assertThrows(IllegalArgumentException.class, () -> outroEstoque.confirmarConsumo(plano, "OUTRO"));
        assertEquals(10, outroEstoque.saldoTotal("A"));
        assertTrue(outroEstoque.historico("A").isEmpty());
        assertEquals(10, lotes.saldoTotal("A"));
        assertTrue(lotes.historico("A").isEmpty());
        assertEquals(1, lotes.confirmarConsumo(plano, "CORRETO").size());
    }

    @Test void planoIgnoraLotesVencidosEDeOutrosProdutos() {
        catalogo.cadastrarProduto("B", "Outro item", "Alimentos",
                CatalogoProdutos.Unidade.UNIDADE, 1, 2, BigDecimal.ONE);
        var instante = new AtomicReference<>(CLOCK.instant());
        var relogio = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zona) { return Clock.fixed(instant(), zona); }
            @Override public Instant instant() { return instante.get(); }
        };
        var agenda = new LotesValidade(catalogo, relogio);
        agenda.receber("A", "VENCIDO", HOJE, 5);
        agenda.receber("A", "VALIDO", HOJE.plusDays(1), 2);
        agenda.receber("B", "OUTRO", HOJE.plusDays(1), 5);
        var antesDoVencimento = agenda.preverConsumo("A", 2);

        instante.set(CLOCK.instant().plusSeconds(86_400));
        assertThrows(IllegalStateException.class,
                () -> agenda.confirmarConsumo(antesDoVencimento, "PED-FICTICIO"));
        assertTrue(agenda.historico("A").isEmpty());
        assertEquals(2, agenda.obter("A", "VALIDO").saldo());
        assertEquals(List.of(new LotesValidade.SeparacaoLote("VALIDO", HOJE.plusDays(1), 2)),
                agenda.planejarConsumo("A", 2));
        assertThrows(IllegalStateException.class, () -> agenda.planejarConsumo("A", 3));
        assertEquals(5, agenda.obter("A", "VENCIDO").saldo());
        assertEquals(5, agenda.obter("B", "OUTRO").saldo());
    }

    @Test void planoInsuficienteNaoCriaSeparacaoParcial() {
        lotes.receber("A", "L1", HOJE, 3);
        assertThrows(IllegalArgumentException.class, () -> lotes.planejarConsumo("A", 0));
        assertThrows(IllegalStateException.class, () -> lotes.planejarConsumo("A", 4));
        assertEquals(3, lotes.saldoTotal("A"));
        assertTrue(lotes.historico("A").isEmpty());
    }

    @Test void consomeQuandoSaldoValidoUltrapassaIntSemPerderOrdem() {
        lotes.receber("A", "L1", HOJE.plusDays(1), 2);
        lotes.receber("A", "L2", HOJE.plusDays(5), Integer.MAX_VALUE);
        var movimentos = lotes.consumir("A", 3, "PED");
        assertEquals(java.util.List.of("L1", "L2"),
                movimentos.stream().map(LotesValidade.ConsumoLote::numero).toList());
        assertEquals(java.util.List.of(2, 1),
                movimentos.stream().map(LotesValidade.ConsumoLote::quantidade).toList());
        assertEquals(Integer.MAX_VALUE - 1, lotes.disponivel("A", HOJE));
    }

    @Test void consultasIntRejeitamTotaisForaDoLimiteEmVezDeRetornarNegativo() {
        lotes.receber("A", "L1", HOJE, Integer.MAX_VALUE);
        assertEquals(Integer.MAX_VALUE, lotes.saldoTotal("A"));
        assertEquals(Integer.MAX_VALUE, lotes.disponivel("A", HOJE));
        lotes.receber("A", "L2", HOJE.plusDays(2), 1);
        assertThrows(ArithmeticException.class, () -> lotes.saldoTotal("A"));
        assertThrows(ArithmeticException.class, () -> lotes.disponivel("A", HOJE));
        assertEquals(1, lotes.disponivel("A", HOJE.plusDays(1)));
        assertTrue(lotes.historico("A").isEmpty());
    }

    @Test void consumoParcialMantemSaldo() {
        lotes.receber("A", "L1", HOJE.plusDays(5), 10);
        lotes.consumir("A", 3, "PED");
        assertEquals(7, lotes.obter("A", "L1").saldo());
        assertEquals(10, lotes.obter("A", "L1").recebido());
    }

    @Test void consumoInsuficienteNaoAlteraNada() {
        lotes.receber("A", "L1", HOJE.plusDays(5), 2);
        assertThrows(IllegalStateException.class, () -> lotes.consumir("A", 3, "PED"));
        assertEquals(2, lotes.obter("A", "L1").saldo());
        assertTrue(lotes.historico("A").isEmpty());
    }

    @Test void consumoComReferenciaVaziaFalha() {
        lotes.receber("A", "L1", HOJE.plusDays(5), 2);
        assertThrows(IllegalArgumentException.class, () -> lotes.consumir("A", 1, ""));
        assertEquals(2, lotes.saldoTotal("A"));
    }

    @Test void historicoRegistraConsumos() {
        lotes.receber("A", "L1", HOJE.plusDays(5), 10);
        lotes.consumir("A", 2, "PED-1");
        var evento = lotes.historico("A").get(0);
        assertEquals("PED-1", evento.referencia());
        assertEquals(CLOCK.instant(), evento.quando());
        assertEquals(2, evento.quantidade());
    }

    @Test void lotesZeradosPodemSerFiltrados() {
        lotes.receber("A", "L1", HOJE.plusDays(5), 1);
        lotes.consumir("A", 1, "PED");
        assertEquals(0, lotes.listar("A", false).size());
        assertEquals(1, lotes.listar("A", true).size());
    }

    @Test void consultaVencimentoDentroDoPrazo() {
        lotes.receber("A", "L1", HOJE.plusDays(2), 1);
        lotes.receber("A", "L2", HOJE.plusDays(10), 1);
        assertEquals(1, lotes.vencendoEm(3).size());
        assertEquals("L1", lotes.vencendoEm(3).get(0).numero());
        assertEquals(2, lotes.vencendoEm(20).size());
    }

    @Test void alertasNaoIncluemLotesQueAindaNaoForamRecebidosNoInstanteUtc() {
        var instante = new AtomicReference<>(CLOCK.instant());
        var relogio = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zona) { return Clock.fixed(instante.get(), zona); }
            @Override public Instant instant() { return instante.get(); }
        };
        var estoque = new LotesValidade(catalogo, relogio);
        var anterior = estoque.receber("A", "ANTERIOR", HOJE.plusDays(1), 2);
        var recebidoEm = CLOCK.instant().plusSeconds(2);
        instante.set(recebidoEm);
        var novo = estoque.receber("A", "NOVO", HOJE, 3);
        instante.set(recebidoEm.minusNanos(1));

        assertEquals(List.of(anterior), estoque.vencendoEm(1));
        assertTrue(estoque.vencendoEm(0).isEmpty());
        assertTrue(estoque.vencidos().isEmpty());
        assertEquals(List.of(novo, anterior), estoque.listar("A", true));
        assertEquals(5, estoque.saldoTotal("A"));

        instante.set(recebidoEm);
        assertEquals(List.of(novo, anterior), estoque.vencendoEm(1));
        instante.set(CLOCK.instant().plusSeconds(86400));
        assertEquals(List.of(novo), estoque.vencidos());
        assertEquals(List.of(anterior), estoque.vencendoEm(0));
    }

    @Test void intervaloNegativoFalha() {
        assertThrows(IllegalArgumentException.class, () -> lotes.vencendoEm(-1));
        assertThrows(IllegalArgumentException.class, () -> lotes.vencendoEm(4000));
    }

    @Test void consultaLoteInexistenteFalha() {
        assertThrows(java.util.NoSuchElementException.class, () -> lotes.obter("A", "X"));
    }

    @Test void listaOrdenadaPorValidade() {
        lotes.receber("A", "L2", HOJE.plusDays(10), 1);
        lotes.receber("A", "L1", HOJE.plusDays(2), 1);
        assertEquals("L1", lotes.listar("A", true).get(0).numero());
    }

    @Test void snapshotDeHistoricoNaoMuda() {
        lotes.receber("A", "L1", HOJE.plusDays(5), 5);
        var snapshot = lotes.historico("A");
        lotes.consumir("A", 1, "PED");
        assertEquals(0, snapshot.size());
        assertEquals(1, lotes.historico("A").size());
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
    }
}
