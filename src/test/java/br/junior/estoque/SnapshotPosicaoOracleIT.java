package br.junior.estoque;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SnapshotPosicaoOracleIT {
    private static final Instant INSTANTE = Instant.parse("2026-01-05T12:30:00.123456789Z");
    private final SnapshotPosicaoOracle repositorio = new SnapshotPosicaoOracle();

    @BeforeAll
    static void criarSchemaIsolado() throws SQLException, IOException {
        try (var conexao = conectar(); var ddl = conexao.createStatement();
             var sql = SnapshotPosicaoOracleIT.class.getResourceAsStream("/oracle/snapshot-posicao.sql")) {
            assertEquals("Oracle", conexao.getMetaData().getDatabaseProductName());
            ddl.execute(new String(Objects.requireNonNull(sql).readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void recuperaCapturaDoDominioEmOutraConexao() throws SQLException {
        var catalogo = new CatalogoProdutos();
        catalogo.cadastrarProduto("MOUSE-01", "Mouse fictício", "Teste",
                CatalogoProdutos.Unidade.UNIDADE, 1, 20, new BigDecimal("35.90"));
        var estoque = new EstoqueLocalizado(catalogo);
        estoque.cadastrarLocal("DEP", "Depósito fictício");
        estoque.receber("MOUSE-01", "DEP", 9, "NF-DEMO");
        estoque.reservar("MOUSE-01", "DEP", 2, "PED-DEMO");
        var entrada = new SnapshotPosicaoOracle.Captura(UUID.randomUUID(), INSTANTE,
                estoque.consultar("MOUSE-01", "DEP"));
        try (var escrita = conectar()) {
            repositorio.registrar(escrita, entrada);
        }
        try (var leitura = conectar()) {
            var saida = repositorio.consultar(leitura, entrada.id()).orElseThrow();
            assertEquals(entrada, saida);
            assertEquals(Instant.parse("2026-01-05T12:30:00.123456Z"), saida.instante());
            assertEquals(7, saida.posicao().disponivel());
        }
    }

    @Test
    void recusaIdentificadorRepetidoSemSobrescrever() throws SQLException {
        try (var conexao = conectar()) {
            var id = UUID.randomUUID();
            var primeira = exemplo(id, 9);
            repositorio.registrar(conexao, primeira);
            var erro = assertThrows(SQLException.class, () -> repositorio.registrar(conexao, exemplo(id, 12)));
            assertEquals(1, erro.getErrorCode(), "Oracle deve rejeitar duplicação da chave primária");
            assertEquals(primeira, repositorio.consultar(conexao, id).orElseThrow());
        }
    }

    @Test
    void respeitaRollbackEIdAusente() throws SQLException {
        var captura = exemplo(UUID.randomUUID(), 9);
        try (var escrita = conectar()) {
            escrita.setAutoCommit(false);
            repositorio.registrar(escrita, captura);
            assertEquals(captura, repositorio.consultar(escrita, captura.id()).orElseThrow());
            escrita.rollback();
        }
        try (var leitura = conectar()) {
            assertTrue(repositorio.consultar(leitura, captura.id()).isEmpty());
            assertTrue(repositorio.consultar(leitura, UUID.randomUUID()).isEmpty());
        }
    }

    @Test
    void bancoRejeitaSaldosInconsistentes() throws SQLException {
        try (var conexao = conectar(); var stmt = conexao.prepareStatement("""
                INSERT INTO estoque_snapshot_posicao
                    (captura_id, capturado_em, sku, local_codigo, quantidade_fisica, quantidade_reservada)
                VALUES (?, SYSTIMESTAMP, 'SKU-DEMO', 'DEP', 1, 2)
                """)) {
            var id = UUID.randomUUID();
            stmt.setString(1, id.toString());
            assertEquals(2290, assertThrows(SQLException.class, stmt::executeUpdate).getErrorCode());
            assertTrue(repositorio.consultar(conexao, id).isEmpty());
        }
    }

    private static SnapshotPosicaoOracle.Captura exemplo(UUID id, int quantidade) {
        return new SnapshotPosicaoOracle.Captura(id, INSTANTE,
                new EstoqueLocalizado.Posicao("SKU-DEMO", "DEP", quantidade, 2));
    }

    private static Connection conectar() throws SQLException {
        String url = System.getenv("ESTOQUE_ORACLE_URL");
        if (url == null || !url.matches("jdbc:oracle:thin:@//127[.]0[.]0[.]1:[1-9][0-9]{0,4}/FREEPDB1")
                || !"estoque_it".equals(System.getenv("ESTOQUE_ORACLE_USUARIO"))) {
            throw new IllegalStateException("Execute o perfil com scripts/testar-oracle.sh");
        }
        var senha = Objects.requireNonNull(System.getenv("ESTOQUE_ORACLE_SENHA"), "senha de teste");
        return DriverManager.getConnection(url, "estoque_it", senha);
    }
}
