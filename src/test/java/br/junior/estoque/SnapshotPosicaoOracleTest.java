package br.junior.estoque;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SnapshotPosicaoOracleTest {
    private static final Instant INSTANTE = Instant.parse("2026-01-05T00:00:00.123456789Z");

    @Test
    void normalizaInstanteParaPrecisaoDoOracle() {
        var posicao = new EstoqueLocalizado.Posicao("SKU-1", "DEP", 5, 1);
        var captura = new SnapshotPosicaoOracle.Captura(UUID.randomUUID(), INSTANTE, posicao);
        assertEquals(Instant.parse("2026-01-05T00:00:00.123456Z"), captura.instante());
        assertEquals(posicao, captura.posicao());
    }

    @Test
    void recusaCodigosAusentesOuAcimaDoLimiteDoSchema() {
        assertThrows(IllegalArgumentException.class, () -> new SnapshotPosicaoOracle.Captura(
                UUID.randomUUID(), INSTANTE, new EstoqueLocalizado.Posicao(" ", "DEP", 5, 1)));
        assertThrows(IllegalArgumentException.class, () -> new SnapshotPosicaoOracle.Captura(
                UUID.randomUUID(), INSTANTE, new EstoqueLocalizado.Posicao("SKU-1", "D".repeat(101), 5, 1)));
    }
}
