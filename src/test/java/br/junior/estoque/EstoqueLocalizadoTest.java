package br.junior.estoque;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EstoqueLocalizadoTest {
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-11-08T12:00:00Z"), ZoneOffset.UTC);
    private CatalogoProdutos catalogo;
    private EstoqueLocalizado estoque;

    @BeforeEach void preparar() {
        catalogo = new CatalogoProdutos(CLOCK);
        catalogo.cadastrarProduto("A", "Teclado", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 5, 20, new BigDecimal("10.00"));
        catalogo.cadastrarProduto("B", "Mouse", "TI",
                CatalogoProdutos.Unidade.UNIDADE, 2, 10, new BigDecimal("5.00"));
        estoque = new EstoqueLocalizado(catalogo, CLOCK);
        estoque.cadastrarLocal("L1", "Depósito");
        estoque.cadastrarLocal("L2", "Loja");
    }

    private static final class RelogioDeTeste extends Clock {
        private int leituras;
        private boolean falha;
        private long ajusteSegundos;

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zona) {
            return Clock.fixed(instant(), zona);
        }

        @Override public Instant instant() {
            if (falha) throw new IllegalStateException("Relógio indisponível");
            return CLOCK.instant().plusSeconds(leituras++ + ajusteSegundos);
        }
    }

    private void usarRelogio(Clock clock) {
        estoque = new EstoqueLocalizado(catalogo, clock);
        estoque.cadastrarLocal("L1", "Depósito");
        estoque.cadastrarLocal("L2", "Loja");
    }

    @Test void historicoNoPeriodoPreservaAsDuasPontasDaTransferencia() {
        usarRelogio(new RelogioDeTeste());
        estoque.receber("A", "L1", 10, "NF");
        estoque.transferir("A", "L1", "L2", 4, "TR");
        estoque.receber("B", "L1", 1, "OUTRA");
        var inicio = CLOCK.instant();
        var instanteTransferencia = inicio.plusSeconds(1);
        var eventos = estoque.historicoNoPeriodo("a", null, instanteTransferencia, instanteTransferencia);
        assertEquals(java.util.List.of(EstoqueLocalizado.TipoEvento.TRANSFERENCIA_ORIGEM,
                EstoqueLocalizado.TipoEvento.TRANSFERENCIA_DESTINO),
                eventos.stream().map(EstoqueLocalizado.Evento::tipo).toList());
        assertEquals(1, estoque.historicoNoPeriodo("A", "l2", inicio, instanteTransferencia).size());
        assertEquals(4, estoque.historicoNoPeriodo(null, null, inicio, inicio.plusSeconds(2)).size());
        assertTrue(estoque.historicoNoPeriodo(null, null, inicio.plusSeconds(3), inicio.plusSeconds(5)).isEmpty());
        assertThrows(UnsupportedOperationException.class, eventos::clear);
        assertThrows(IllegalArgumentException.class,
                () -> estoque.historicoNoPeriodo(null, null, instanteTransferencia, inicio));
        assertThrows(IllegalArgumentException.class,
                () -> estoque.historicoNoPeriodo(null, null, null, inicio));
        assertEquals(4, estoque.historico(null, null).size());
        assertEquals(6, estoque.consultar("A", "L1").quantidadeFisica());
    }

    @Test void transferenciaUsaMesmoInstanteNaOrigemENoDestino() {
        usarRelogio(new RelogioDeTeste());
        estoque.receber("A", "L1", 10, "NF");
        estoque.transferir("A", "L1", "L2", 4, "TR");
        var eventos = estoque.historico("A", null);
        assertEquals(CLOCK.instant().plusSeconds(1), eventos.get(1).quando());
        assertEquals(eventos.get(1).quando(), eventos.get(2).quando());
    }

    @Test void reservaESeuHistoricoUsamOMesmoInstanteEmCadaOperacao() {
        usarRelogio(new RelogioDeTeste());
        estoque.receber("A", "L1", 10, "NF");
        var primeira = estoque.reservar("A", "L1", 3, "PED-1");
        var segunda = estoque.reservar("A", "L1", 4, "PED-2");
        var cancelada = estoque.cancelarReserva(primeira.id());
        var atendida = estoque.atenderReserva(segunda.id());
        var eventos = estoque.historico("A", "L1");
        assertEquals(primeira.criadaEm(), eventos.get(1).quando());
        assertEquals(segunda.criadaEm(), eventos.get(2).quando());
        assertEquals(cancelada.finalizadaEm(), eventos.get(3).quando());
        assertEquals(atendida.finalizadaEm(), eventos.get(4).quando());
    }

    @Test void historicoDistingueCancelamentosDeReservasIdenticas() {
        estoque.receber("A", "L1", 10, "NF");
        var primeira = estoque.reservar("A", "L1", 2, "PED");
        estoque.reservar("A", "L1", 2, "PED");
        estoque.cancelarReserva(primeira.id());
        var history1 = estoque.historico("A", "L1");

        usarRelogio(CLOCK);
        estoque.receber("A", "L1", 10, "NF");
        estoque.reservar("A", "L1", 2, "PED");
        var segunda = estoque.reservar("A", "L1", 2, "PED");
        estoque.cancelarReserva(segunda.id());
        var history2 = estoque.historico("A", "L1");

        assertNotEquals(history1, history2,
                "Histórico deve identificar qual reserva foi cancelada");
    }

    @Test void correlacionaCriacaoCancelamentoEAtendimentoPeloId() {
        estoque.receber("A", "L1", 10, "NF");
        var primeira = estoque.reservar("A", "L1", 2, "PED");
        var segunda = estoque.reservar("A", "L1", 2, "PED");
        estoque.atenderReserva(segunda.id());
        estoque.cancelarReserva(primeira.id());

        var eventos = estoque.historico("A", "L1");
        assertNull(eventos.get(0).reservaId());
        var a = estoque.historicoReserva(primeira.id());
        var b = estoque.historicoReserva(segunda.id());
        assertEquals(java.util.List.of(EstoqueLocalizado.TipoEvento.RESERVA,
                EstoqueLocalizado.TipoEvento.CANCELAMENTO), a.stream().map(EstoqueLocalizado.Evento::tipo).toList());
        assertEquals(java.util.List.of(EstoqueLocalizado.TipoEvento.RESERVA,
                EstoqueLocalizado.TipoEvento.ATENDIMENTO), b.stream().map(EstoqueLocalizado.Evento::tipo).toList());
        assertTrue(a.stream().allMatch(e -> e.reservaId().equals(primeira.id())));
        assertTrue(b.stream().allMatch(e -> e.reservaId().equals(segunda.id())));
        assertThrows(UnsupportedOperationException.class, () -> a.clear());
        assertThrows(java.util.NoSuchElementException.class, () -> estoque.historicoReserva(999));
        assertEquals(new EstoqueLocalizado.Posicao("A", "L1", 8, 0), estoque.consultar("A", "L1"));
    }

    @Test void falhaDoRelogioNaoAlteraSaldoReservaNemSequencia() {
        var clock = new RelogioDeTeste();
        usarRelogio(clock);
        estoque.receber("A", "L1", 10, "NF");
        var reserva = estoque.reservar("A", "L1", 2, "PED");
        var antes = estoque.historico(null, null);

        clock.falha = true;
        assertThrows(IllegalStateException.class, () -> estoque.transferir("A", "L1", "L2", 4, "TR"));
        assertThrows(IllegalStateException.class, () -> estoque.receber("A", "L1", 1, "NF2"));
        assertThrows(IllegalStateException.class, () -> estoque.retirar("A", "L1", 1, "VENDA"));
        assertThrows(IllegalStateException.class, () -> estoque.ajustarInventario("A", "L1", 14, "Contagem"));
        assertThrows(IllegalStateException.class, () -> estoque.reservar("A", "L1", 1, "PED2"));
        assertThrows(IllegalStateException.class, () -> estoque.cancelarReserva(reserva.id()));
        assertThrows(IllegalStateException.class, () -> estoque.atenderReserva(reserva.id()));
        assertEquals(10, estoque.consultar("A", "L1").quantidadeFisica());
        assertEquals(0, estoque.consultar("A", "L2").quantidadeFisica());
        assertEquals(java.util.List.of(reserva), estoque.listarReservas(null));
        assertEquals(antes, estoque.historico(null, null));

        clock.falha = false;
        assertEquals(reserva.id() + 1, estoque.reservar("A", "L1", 1, "PED2").id());
        assertEquals(3L, estoque.historico(null, null).get(2).sequencia());
    }

    @Test void relogioRecuadoNaoFinalizaReservasNemAlteraHistorico() {
        var clock = new RelogioDeTeste();
        usarRelogio(clock);
        estoque.receber("A", "L1", 10, "NF");
        var cancelamento = estoque.reservar("A", "L1", 2, "PED-1");
        var atendimento = estoque.reservar("A", "L1", 3, "PED-2");
        var posicaoAntes = estoque.consultar("A", "L1");
        var reservasAntes = estoque.listarReservas(null);
        var eventosAntes = estoque.historico(null, null);

        clock.ajusteSegundos = -60;
        assertThrows(IllegalStateException.class, () -> estoque.cancelarReserva(cancelamento.id()));
        assertThrows(IllegalStateException.class, () -> estoque.atenderReserva(atendimento.id()));
        assertEquals(posicaoAntes, estoque.consultar("A", "L1"));
        assertEquals(reservasAntes, estoque.listarReservas(null));
        assertEquals(eventosAntes, estoque.historico(null, null));

        // O mesmo instante da criação é válido, inclusive se o relógio não avançar.
        clock.ajusteSegundos = -4;
        assertEquals(cancelamento.criadaEm(), estoque.cancelarReserva(cancelamento.id()).finalizadaEm());
        assertEquals(atendimento.criadaEm(), estoque.atenderReserva(atendimento.id()).finalizadaEm());
        assertEquals(7, estoque.consultar("A", "L1").disponivel());
        var eventos = estoque.historico(null, null);
        assertEquals(4L, eventos.get(3).sequencia());
        assertEquals(5L, eventos.get(4).sequencia());
    }

    @Test void localNormalizaCodigo() {
        assertEquals("L3", estoque.cadastrarLocal(" l3 ", " Filial ").codigo());
        assertEquals("Filial", estoque.obterLocal("L3").descricao());
    }

    @Test void localDuplicadoFalha() {
        assertThrows(IllegalStateException.class, () -> estoque.cadastrarLocal("l1", "Outro"));
        assertEquals(2, estoque.listarLocais(false).size());
    }

    @Test void localInexistenteFalha() {
        assertThrows(java.util.NoSuchElementException.class, () -> estoque.obterLocal("L99"));
    }

    @Test void localPodeSerDesativado() {
        estoque.alterarLocal("L2", "Loja", false);
        assertEquals(1, estoque.listarLocais(true).size());
        assertThrows(IllegalStateException.class, () -> estoque.receber("A", "L2", 1, "NF"));
    }

    @Test void naoDesativaLocalComReserva() {
        estoque.receber("A", "L1", 5, "NF");
        var r = estoque.reservar("A", "L1", 2, "PED");
        assertThrows(IllegalStateException.class, () -> estoque.alterarLocal("L1", "Depósito", false));
        estoque.cancelarReserva(r.id());
        assertFalse(estoque.alterarLocal("L1", "Depósito", false).ativo());
    }

    @Test void recebeEConsultaSaldo() {
        var posicao = estoque.receber("A", "L1", 10, "NF-1");
        assertEquals(10, posicao.quantidadeFisica());
        assertEquals(0, posicao.quantidadeReservada());
        assertEquals(10, posicao.disponivel());
        assertEquals(10, estoque.saldoTotal("A"));
    }

    @Test void entradaZeroOuNegativaNaoAlteraSaldo() {
        assertThrows(IllegalArgumentException.class, () -> estoque.receber("A", "L1", 0, "NF"));
        assertThrows(IllegalArgumentException.class, () -> estoque.receber("A", "L1", -1, "NF"));
        assertEquals(0, estoque.consultar("A", "L1").quantidadeFisica());
        assertTrue(estoque.historico(null, null).isEmpty());
    }

    @Test void entradaComReferenciaInvalidaFalha() {
        assertThrows(IllegalArgumentException.class, () -> estoque.receber("A", "L1", 1, ""));
        assertEquals(0, estoque.saldoTotal("A"));
    }

    @Test void entradaOverflowNaoAlteraSaldoNemHistorico() {
        estoque.receber("A", "L1", Integer.MAX_VALUE, "NF");
        assertThrows(ArithmeticException.class, () -> estoque.receber("A", "L1", 1, "NF"));
        assertEquals(Integer.MAX_VALUE, estoque.saldoTotal("A"));
        assertEquals(1, estoque.historico(null, null).size());
    }

    @Test void totaisIntNaoTransbordamAoSomarLocais() {
        estoque.receber("A", "L1", Integer.MAX_VALUE, "NF-1");
        estoque.receber("A", "L2", 2, "NF-2");
        assertThrows(ArithmeticException.class, () -> estoque.saldoTotal("A"));
        assertThrows(ArithmeticException.class, () -> estoque.disponivelTotal("A"));
        assertEquals((long) Integer.MAX_VALUE + 2L, estoque.saldoTotalLong("A"));
        assertEquals((long) Integer.MAX_VALUE + 2L, estoque.disponivelTotalLong("A"));

        estoque.reservar("A", "L2", 2, "PED-1");
        assertEquals(Integer.MAX_VALUE, estoque.disponivelTotal("A"));
        assertEquals((long) Integer.MAX_VALUE, estoque.disponivelTotalLong("A"));
        assertEquals(0L, estoque.saldoTotalLong("B"));
        assertThrows(ArithmeticException.class, () -> estoque.saldoTotal("A"));
    }

    @Test void retiraSaldoDisponivel() {
        estoque.receber("A", "L1", 10, "NF");
        var posicao = estoque.retirar("A", "L1", 3, "PED");
        assertEquals(7, posicao.quantidadeFisica());
        assertEquals(2, estoque.historico("A", "L1").size());
    }

    @Test void retiradaInsuficienteNaoMovimenta() {
        estoque.receber("A", "L1", 2, "NF");
        assertThrows(IllegalStateException.class, () -> estoque.retirar("A", "L1", 3, "PED"));
        assertEquals(2, estoque.saldoTotal("A"));
        assertEquals(1, estoque.historico(null, null).size());
    }

    @Test void transfereEntreLocaisSemAlterarTotal() {
        estoque.receber("A", "L1", 10, "NF");
        estoque.transferir("A", "L1", "L2", 4, "TR-1");
        assertEquals(6, estoque.consultar("A", "L1").quantidadeFisica());
        assertEquals(4, estoque.consultar("A", "L2").quantidadeFisica());
        assertEquals(10, estoque.saldoTotal("A"));
        assertEquals(3, estoque.historico("A", null).size());
    }

    @Test void naoTransfereParaMesmoLocal() {
        estoque.receber("A", "L1", 10, "NF");
        assertThrows(IllegalArgumentException.class,
                () -> estoque.transferir("A", "L1", "l1", 1, "TR"));
        assertEquals(10, estoque.saldoTotal("A"));
    }

    @Test void transferenciaInsuficienteNaoAlteraDestino() {
        estoque.receber("A", "L1", 2, "NF");
        assertThrows(IllegalStateException.class,
                () -> estoque.transferir("A", "L1", "L2", 3, "TR"));
        assertEquals(0, estoque.consultar("A", "L2").quantidadeFisica());
    }

    @Test void transferenciaOverflowNaoAlteraOrigem() {
        estoque.receber("A", "L1", 1, "NF");
        estoque.receber("A", "L2", Integer.MAX_VALUE, "NF");
        assertThrows(ArithmeticException.class,
                () -> estoque.transferir("A", "L1", "L2", 1, "TR"));
        assertEquals(1, estoque.consultar("A", "L1").quantidadeFisica());
        assertEquals(2, estoque.historico(null, null).size());
    }

    @Test void reservaReduzDisponivelSemAlterarFisico() {
        estoque.receber("A", "L1", 10, "NF");
        var r = estoque.reservar("A", "L1", 4, "PED");
        assertEquals(EstoqueLocalizado.EstadoReserva.ATIVA, r.estado());
        assertEquals(10, estoque.consultar("A", "L1").quantidadeFisica());
        assertEquals(4, estoque.consultar("A", "L1").quantidadeReservada());
        assertEquals(6, estoque.consultar("A", "L1").disponivel());
    }

    @Test void reservaImpedeRetiradaDeSaldoComprometido() {
        estoque.receber("A", "L1", 10, "NF");
        estoque.reservar("A", "L1", 8, "PED");
        assertThrows(IllegalStateException.class, () -> estoque.retirar("A", "L1", 3, "VENDA"));
        assertThrows(IllegalStateException.class,
                () -> estoque.transferir("A", "L1", "L2", 3, "TR"));
    }

    @Test void reservaNaoPodeExcederDisponivel() {
        estoque.receber("A", "L1", 5, "NF");
        estoque.reservar("A", "L1", 4, "PED");
        assertThrows(IllegalStateException.class, () -> estoque.reservar("A", "L1", 2, "PED2"));
        assertEquals(1, estoque.listarReservas(null).size());
    }

    @Test void cancelarReservaLiberaDisponivel() {
        estoque.receber("A", "L1", 5, "NF");
        var r = estoque.reservar("A", "L1", 3, "PED");
        assertEquals(EstoqueLocalizado.EstadoReserva.CANCELADA,
                estoque.cancelarReserva(r.id()).estado());
        assertEquals(5, estoque.consultar("A", "L1").disponivel());
        assertThrows(IllegalStateException.class, () -> estoque.cancelarReserva(r.id()));
    }

    @Test void atenderReservaReduzFisico() {
        estoque.receber("A", "L1", 10, "NF");
        var r = estoque.reservar("A", "L1", 4, "PED");
        assertEquals(EstoqueLocalizado.EstadoReserva.ATENDIDA,
                estoque.atenderReserva(r.id()).estado());
        assertEquals(6, estoque.consultar("A", "L1").quantidadeFisica());
        assertEquals(0, estoque.consultar("A", "L1").quantidadeReservada());
        assertThrows(IllegalStateException.class, () -> estoque.atenderReserva(r.id()));
    }

    @Test void ajusteDeInventarioAumentaEDiminui() {
        estoque.receber("A", "L1", 10, "NF");
        estoque.ajustarInventario("A", "L1", 12, "Contagem");
        estoque.ajustarInventario("A", "L1", 7, "Contagem");
        assertEquals(7, estoque.saldoTotal("A"));
        assertEquals(3, estoque.historico("A", "L1").size());
    }

    @Test void ajusteNaoPodeViolarReservas() {
        estoque.receber("A", "L1", 10, "NF");
        estoque.reservar("A", "L1", 7, "PED");
        assertThrows(IllegalStateException.class,
                () -> estoque.ajustarInventario("A", "L1", 6, "Contagem"));
        assertEquals(10, estoque.saldoTotal("A"));
    }

    @Test void ajusteSemDiferencaNaoGeraEvento() {
        estoque.receber("A", "L1", 10, "NF");
        estoque.ajustarInventario("A", "L1", 10, "Contagem");
        assertEquals(1, estoque.historico(null, null).size());
    }

    @Test void posicoesSaoOrdenadas() {
        estoque.receber("B", "L2", 1, "NF");
        estoque.receber("A", "L2", 2, "NF");
        estoque.receber("A", "L1", 3, "NF");
        assertEquals(java.util.List.of("A/L1", "A/L2", "B/L2"),
                estoque.listarPosicoes(null).stream()
                        .map(p -> p.sku() + "/" + p.local()).toList());
    }

    @Test void historicoTemSequenciaERelogio() {
        estoque.receber("A", "L1", 5, "NF");
        estoque.retirar("A", "L1", 2, "VENDA");
        var eventos = estoque.historico("A", "L1");
        assertEquals(1L, eventos.get(0).sequencia());
        assertEquals(2L, eventos.get(1).sequencia());
        assertEquals(CLOCK.instant(), eventos.get(0).quando());
        assertEquals(3, eventos.get(1).saldoApos());
    }

    @Test void historicoESnapshotsNaoSaoMutaveis() {
        estoque.receber("A", "L1", 5, "NF");
        var eventos = estoque.historico(null, null);
        var posicoes = estoque.listarPosicoes(null);
        assertThrows(UnsupportedOperationException.class, eventos::clear);
        assertThrows(UnsupportedOperationException.class, posicoes::clear);
        estoque.receber("A", "L1", 1, "NF2");
        assertEquals(1, eventos.size());
    }

    @Test void produtoInativoNaoRecebeNovasEntradas() {
        catalogo.alterarAtivo("A", false);
        assertThrows(IllegalStateException.class, () -> estoque.receber("A", "L1", 1, "NF"));
    }

    @Test void reservaInexistenteFalha() {
        assertThrows(java.util.NoSuchElementException.class, () -> estoque.obterReserva(99));
        assertThrows(java.util.NoSuchElementException.class, () -> estoque.cancelarReserva(99));
    }
}
